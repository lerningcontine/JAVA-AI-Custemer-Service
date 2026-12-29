package com.rootbridge.zhixiang.humancustomerservice.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.humancustomerservice.config.HumanProperties;
import com.rootbridge.zhixiang.humancustomerservice.repo.HumanChatRepository;
import io.netty.channel.Channel;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 人工客服实时会话核心（Netty WebSocket 事件 → 业务状态）。
 * <p>
 * 规则：
 * <ul>
 *   <li>在线客服 = 已建立 WebSocket 且发送了 {@code agent_online} 的「人工客服」角色账号；</li>
 *   <li>客户在 AI 问答中触发「转人工」→ 前端的 WebSocket 发送 {@code transfer}；</li>
 *   <li>有在线且未满负载（默认每人 3 个并行会话）的客服时立即自动分配并通知双方；</li>
 *   <li>没有可用客服时进入等待队列，客服上线 / 会话释放时按队列顺序自动接入；</li>
 *   <li>客服断开连接时，其进行中会话自动转给其他在线客服；无人可接则退回队列并通知客户；</li>
 *   <li>客户断开连接后保留 {@code human.user-offline-close-seconds} 秒宽限期，重连可恢复，超时自动结束。</li>
 * </ul>
 */
@Component
public class HumanChatHub {

    private static final Logger log = LoggerFactory.getLogger(HumanChatHub.class);
    private static final int MAX_CONTENT = 2000;
    private static final int MAX_SESSIONS_PER_AGENT_VIEW = 50;

    private final HumanChatRepository repo;
    private final ObjectMapper mapper;
    private final HumanProperties props;

    private final Map<String, ClientConn> conns = new ConcurrentHashMap<>();
    private final Map<Long, ClientConn> userChannels = new ConcurrentHashMap<>();
    private final Map<Long, ClientConn> agentChannels = new ConcurrentHashMap<>();
    private final Map<String, LiveSession> sessions = new ConcurrentHashMap<>();
    private final Map<Long, String> userSession = new ConcurrentHashMap<>();
    private final Map<Long, Set<String>> agentSessions = new ConcurrentHashMap<>();
    private final Map<Long, Long> agentLastAssign = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> pendingUserClose = new ConcurrentHashMap<>();
    /** 等待队列（sessionId，先进先出）；访问需持有 this 锁 */
    private final LinkedHashSet<String> waiting = new LinkedHashSet<>();

    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "human-chat-timer");
        t.setDaemon(true);
        return t;
    });

    public HumanChatHub(HumanChatRepository repo, ObjectMapper mapper, HumanProperties props) {
        this.repo = repo;
        this.mapper = mapper;
        this.props = props;
    }

    @PreDestroy
    public void shutdown() {
        timer.shutdownNow();
    }

    // ==================== WebSocket 生命周期 ====================

    public void onOpen(Channel ch) {
        Long userId = ch.attr(WsAttrs.USER_ID).get();
        String username = ch.attr(WsAttrs.USERNAME).get();
        Boolean agentRole = ch.attr(WsAttrs.AGENT_ROLE).get();
        if (userId == null) {
            ch.close();
            return;
        }
        String name = repo.displayName(userId);
        if (name == null || name.isBlank() || name.equals("用户" + userId)) {
            name = username != null && !username.isBlank() ? username : "用户" + userId;
        }
        ClientConn conn = new ClientConn(ch, userId, name, Boolean.TRUE.equals(agentRole));
        conns.put(ch.id().asLongText(), conn);
        userChannels.put(userId, conn);

        Map<String, Object> hello = new LinkedHashMap<>();
        hello.put("type", "hello");
        hello.put("userId", userId);
        hello.put("name", name);
        hello.put("canAgent", conn.agentRole);
        hello.put("onlineAgents", agentChannels.size());
        hello.put("waitingCount", waitingCount());
        send(conn, hello);
        log.debug("WS 连接建立 userId={} name={} canAgent={}", userId, name, conn.agentRole);
    }

    public void onText(Channel ch, String text) {
        ClientConn conn = conns.get(ch.id().asLongText());
        if (conn == null) {
            return;
        }
        JsonNode node;
        try {
            node = mapper.readTree(text);
        } catch (Exception e) {
            sendError(conn, "消息格式错误（需为 JSON）");
            return;
        }
        String type = node.path("type").asText("");
        try {
            switch (type) {
                case "ping" -> send(conn, Map.of("type", "pong", "ts", System.currentTimeMillis()));
                case "transfer" -> handleTransfer(conn, node);
                case "resume" -> handleResume(conn, node);
                case "message" -> handleMessage(conn, node);
                case "cancel_transfer", "cancelTransfer" -> handleCancel(conn);
                case "end_session", "endSession" -> handleCustomerEnd(conn);
                case "agent_online", "agentOnline" -> handleAgentOnline(conn);
                case "agent_offline", "agentOffline" -> handleAgentOffline(conn);
                case "close_session", "closeSession" -> handleAgentClose(conn, node);
                default -> sendError(conn, "未知消息类型：" + type);
            }
        } catch (Exception e) {
            log.warn("处理 WS 消息失败 type={} userId={} err={}", type, conn.userId, e.getMessage(), e);
            sendError(conn, "服务处理异常，请重试");
        }
    }

    /** 连接断开（含异常关闭） */
    public void onClose(Channel ch) {
        ClientConn conn = conns.remove(ch.id().asLongText());
        if (conn == null) {
            return;
        }
        boolean wasAgentOnline = false;
        synchronized (this) {
            if (agentChannels.remove(conn.userId, conn)) {
                conn.agentOnline = false;
                wasAgentOnline = true;
                requeueAgentSessionsLocked(conn.userId);
                broadcastStatsLocked();
                assignWaitingLocked();
            }
        }
        if (wasAgentOnline) {
            notifyQueuePositions();
        }

        boolean latestUserConn = userChannels.remove(conn.userId, conn);
        if (!latestUserConn) {
            return;
        }
        String sid = userSession.get(conn.userId);
        LiveSession s = sid == null ? null : sessions.get(sid);
        if (s == null || !conn.userId.equals(s.userId)) {
            return;
        }
        if ("WAITING".equals(s.status)) {
            synchronized (this) {
                closeLiveLocked(s, "system", "用户已离线，已取消排队");
                assignWaitingLocked();
            }
            notifyQueuePositions();
        } else if ("ACTIVE".equals(s.status)) {
            ClientConn ac = s.agentId == null ? null : agentChannels.get(s.agentId);
            if (ac != null) {
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("type", "user_offline");
                ev.put("sessionId", s.id);
                ev.put("graceSeconds", props.getUserOfflineCloseSeconds());
                ev.put("message", "用户连接已断开，正在等待重连…");
                send(ac, ev);
            }
            scheduleUserOfflineClose(s.id, conn.userId);
        }
    }

    public void onIdle(Channel ch) {
        ch.close();
    }

    // ==================== 客户侧逻辑 ====================

    private void handleTransfer(ClientConn c, JsonNode node) {
        String question = text(node, "question");
        if (question == null || question.isBlank()) {
            question = "用户希望转接人工客服";
        }
        question = clip(question.trim(), 1000);
        String aiConv = text(node, "aiConversationId");

        synchronized (this) {
            LiveSession existing = currentLiveOfUserLocked(c.userId);
            if (existing != null && "ACTIVE".equals(existing.status)) {
                sendSessionResumed(c, existing);
                return;
            }
            if (existing != null && "WAITING".equals(existing.status)) {
                sendQueued(c, existing);
                return;
            }

            long now = System.currentTimeMillis();
            String id = "hs" + UUID.randomUUID().toString().replace("-", "");
            LiveSession s = new LiveSession(id, c.userId, c.name, question, aiConv, now);
            sessions.put(id, s);
            userSession.put(c.userId, id);
            waiting.add(id);
            try {
                repo.saveSession(id, c.userId, c.name, aiConv, question, now);
            } catch (Exception e) {
                log.warn("保存人工会话失败：{}", e.getMessage());
            }
            Map<String, Object> first = addMessage(s, "user", c.userId, c.name, question);
            send(c, event("message", first));

            assignWaitingLocked();
            if ("WAITING".equals(s.status)) {
                sendQueued(c, s);
            }
        }
        notifyQueuePositions();
    }

    private void handleResume(ClientConn c, JsonNode node) {
        String sid = text(node, "sessionId");
        LiveSession s = null;
        if (sid != null && !sid.isBlank()) {
            s = sessions.get(sid);
        } else {
            String cur = userSession.get(c.userId);
            s = cur == null ? null : sessions.get(cur);
        }
        if (s == null || !c.userId.equals(s.userId) || "CLOSED".equals(s.status)) {
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("type", "session_closed");
            ev.put("sessionId", sid);
            ev.put("by", "system");
            ev.put("reason", "会话已结束");
            send(c, ev);
            return;
        }
        userSession.put(c.userId, s.id);
        ScheduledFuture<?> f = pendingUserClose.remove(s.id);
        if (f != null) {
            f.cancel(false);
        }
        if ("ACTIVE".equals(s.status)) {
            sendSessionResumed(c, s);
            ClientConn ac = s.agentId == null ? null : agentChannels.get(s.agentId);
            if (ac != null) {
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("type", "user_online");
                ev.put("sessionId", s.id);
                ev.put("message", "用户已重新连接");
                send(ac, ev);
            }
        } else {
            sendQueued(c, s);
        }
    }

    private void handleMessage(ClientConn c, JsonNode node) {
        String content = text(node, "content");
        if (content == null || content.isBlank()) {
            return;
        }
        content = content.trim();
        if (content.length() > MAX_CONTENT) {
            sendError(c, "消息过长，请控制在 " + MAX_CONTENT + " 字以内");
            return;
        }
        // 客服身份且携带 sessionId：按客服消息处理
        if (c.agentRole && c.agentOnline && text(node, "sessionId") != null && !text(node, "sessionId").isBlank()) {
            handleAgentMessage(c, node, content);
            return;
        }
        LiveSession s;
        synchronized (this) {
            String sid = userSession.get(c.userId);
            s = sid == null ? null : sessions.get(sid);
        }
        if (s == null || !"ACTIVE".equals(s.status) || !c.userId.equals(s.userId)) {
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("type", "error");
            ev.put("code", "NO_SESSION");
            ev.put("message", "当前没有进行中的人工会话，请先发起转人工");
            send(c, ev);
            return;
        }
        Map<String, Object> msg = addMessage(s, "user", c.userId, c.name, content);
        send(c, event("message", msg));
        ClientConn ac = s.agentId == null ? null : agentChannels.get(s.agentId);
        if (ac != null) {
            send(ac, event("message", msg));
        }
    }

    private void handleAgentMessage(ClientConn c, JsonNode node, String content) {
        String sid = text(node, "sessionId");
        LiveSession s = sid == null ? null : sessions.get(sid);
        if (s == null || !"ACTIVE".equals(s.status) || !c.userId.equals(s.agentId)) {
            sendError(c, "会话不存在或已结束");
            return;
        }
        Map<String, Object> msg = addMessage(s, "agent", c.userId, c.name, content);
        send(c, event("message", msg));
        ClientConn uc = userChannels.get(s.userId);
        if (uc != null) {
            send(uc, event("message", msg));
        }
    }

    private void handleCancel(ClientConn c) {
        closeCurrentByUser(c, "已取消转人工");
    }

    private void handleCustomerEnd(ClientConn c) {
        closeCurrentByUser(c, "用户已结束本次人工服务");
    }

    private void closeCurrentByUser(ClientConn c, String reason) {
        boolean changed = false;
        synchronized (this) {
            String sid = userSession.get(c.userId);
            LiveSession s = sid == null ? null : sessions.get(sid);
            if (s != null && !"CLOSED".equals(s.status) && c.userId.equals(s.userId)) {
                closeLiveLocked(s, "user", reason);
                changed = true;
                assignWaitingLocked();
            }
        }
        if (changed) {
            notifyQueuePositions();
        }
    }

    // ==================== 客服侧逻辑 ====================

    private void handleAgentOnline(ClientConn c) {
        if (!c.agentRole) {
            sendError(c, "当前账号不是人工客服角色，无法上线接待");
            return;
        }
        synchronized (this) {
            agentChannels.put(c.userId, c);
            c.agentOnline = true;
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("type", "agent_state");
            state.put("online", true);
            state.put("onlineAgents", agentChannels.size());
            state.put("waitingCount", waiting.size());
            state.put("capacity", props.getAgentCapacity());
            send(c, state);
            broadcastStatsLocked();
            assignWaitingLocked();
        }
        notifyQueuePositions();
    }

    private void handleAgentOffline(ClientConn c) {
        boolean changed;
        synchronized (this) {
            changed = agentChannels.remove(c.userId, c);
            c.agentOnline = false;
            if (changed) {
                requeueAgentSessionsLocked(c.userId);
                assignWaitingLocked();
            }
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("type", "agent_state");
            state.put("online", false);
            state.put("onlineAgents", agentChannels.size());
            state.put("waitingCount", waiting.size());
            state.put("capacity", props.getAgentCapacity());
            send(c, state);
            broadcastStatsLocked();
        }
        if (changed) {
            notifyQueuePositions();
        }
    }

    private void handleAgentClose(ClientConn c, JsonNode node) {
        if (!c.agentRole) {
            sendError(c, "当前账号不是人工客服角色");
            return;
        }
        String sid = text(node, "sessionId");
        LiveSession s = sid == null ? null : sessions.get(sid);
        boolean changed = false;
        synchronized (this) {
            if (s != null && "ACTIVE".equals(s.status) && c.userId.equals(s.agentId)) {
                closeLiveLocked(s, "agent", "客服已结束本次人工服务");
                changed = true;
                assignWaitingLocked();
                broadcastStatsLocked();
            }
        }
        if (!changed) {
            sendError(c, "会话不存在或已结束");
        } else {
            notifyQueuePositions();
        }
    }

    // ==================== 分配与队列 ====================

    /** 调用方需持有 this 锁 */
    private void assignWaitingLocked() {
        while (!waiting.isEmpty()) {
            Iterator<String> it = waiting.iterator();
            String sid = it.next();
            LiveSession s = sessions.get(sid);
            if (s == null || !"WAITING".equals(s.status)) {
                it.remove();
                continue;
            }
            ClientConn agent = pickAgentLocked();
            if (agent == null) {
                break;
            }
            it.remove();
            doAssignLocked(s, agent);
        }
    }

    /** 调用方需持有 this 锁：选在线、未满负载且当前会话数最少的客服（同负载时选最久未分配的） */
    private ClientConn pickAgentLocked() {
        ClientConn best = null;
        int bestLoad = Integer.MAX_VALUE;
        long bestTs = Long.MAX_VALUE;
        for (ClientConn a : agentChannels.values()) {
            if (!a.agentOnline) {
                continue;
            }
            int load = activeCountLocked(a.userId);
            if (load >= Math.max(1, props.getAgentCapacity())) {
                continue;
            }
            long ts = agentLastAssign.getOrDefault(a.userId, 0L);
            if (load < bestLoad || (load == bestLoad && ts < bestTs)) {
                best = a;
                bestLoad = load;
                bestTs = ts;
            }
        }
        return best;
    }

    /** 调用方需持有 this 锁 */
    private int activeCountLocked(Long agentId) {
        Set<String> set = agentSessions.get(agentId);
        if (set == null) {
            return 0;
        }
        int n = 0;
        for (String sid : set) {
            LiveSession s = sessions.get(sid);
            if (s != null && "ACTIVE".equals(s.status) && agentId.equals(s.agentId)) {
                n++;
            }
        }
        return n;
    }

    /** 调用方需持有 this 锁 */
    private void doAssignLocked(LiveSession s, ClientConn agent) {
        long now = System.currentTimeMillis();
        s.agentId = agent.userId;
        s.agentName = agent.name;
        s.status = "ACTIVE";
        s.acceptedAt = now;
        s.updatedAt = now;
        agentSessions.computeIfAbsent(agent.userId, k -> ConcurrentHashMap.newKeySet()).add(s.id);
        agentLastAssign.put(agent.userId, now);
        try {
            repo.assignSession(s.id, agent.userId, agent.name, now);
        } catch (Exception e) {
            log.warn("更新会话分配失败：{}", e.getMessage());
        }

        Map<String, Object> sys = addMessage(s, "system", null, null,
                "客服「" + agent.name + "」已接入本次人工服务");
        Map<String, Object> greet = addMessage(s, "agent", agent.userId, agent.name,
                "您好，我是人工客服「" + agent.name + "」，已了解您的问题，马上为您处理～");

        ClientConn uc = userChannels.get(s.userId);
        if (uc != null) {
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("type", "agent_joined");
            ev.put("sessionId", s.id);
            ev.put("agent", Map.of("id", agent.userId, "name", agent.name));
            ev.put("status", "ACTIVE");
            ev.put("acceptedAt", now);
            ev.put("messages", List.of(sys, greet));
            send(uc, ev);
        }

        List<Map<String, Object>> history = mergedHistoryForAgent(s.aiConversationId, s.userId, loadMessagesSafe(s.id));
        if (history.isEmpty()) {
            Map<String, Object> q = baseMessage(s.id, "user", s.userId, s.userName, s.question, s.createdAt);
            history = List.of(q, sys, greet);
        }
        Map<String, Object> assigned = new LinkedHashMap<>();
        assigned.put("type", "session_assigned");
        assigned.put("session", sessionView(s));
        assigned.put("messages", history);
        send(agent, assigned);
        broadcastStatsLocked();
        log.info("转人工已自动分配：session={} user={} -> agent={}", s.id, s.userId, agent.userId);
    }

    /**
     * 客服离线/断线：其进行中会话优先转给其他在线客服；无人可接则退回队列等待。
     * 调用方需持有 this 锁。
     */
    private void requeueAgentSessionsLocked(Long agentId) {
        Set<String> set = agentSessions.get(agentId);
        if (set == null) {
            return;
        }
        for (String sid : new ArrayList<>(set)) {
            LiveSession s = sessions.get(sid);
            if (s == null || !"ACTIVE".equals(s.status) || !agentId.equals(s.agentId)) {
                set.remove(sid);
                continue;
            }
            set.remove(sid);
            ClientConn other = pickAgentLocked();
            if (other != null && !other.userId.equals(agentId)) {
                long now = System.currentTimeMillis();
                s.agentId = other.userId;
                s.agentName = other.name;
                s.acceptedAt = now;
                s.updatedAt = now;
                agentSessions.computeIfAbsent(other.userId, k -> ConcurrentHashMap.newKeySet()).add(s.id);
                agentLastAssign.put(other.userId, now);
                try {
                    repo.assignSession(s.id, other.userId, other.name, now);
                } catch (Exception e) {
                    log.warn("转接会话失败：{}", e.getMessage());
                }
                Map<String, Object> sys = addMessage(s, "system", null, null,
                        "原客服已离线，已为您转接客服「" + other.name + "」");
                ClientConn uc = userChannels.get(s.userId);
                if (uc != null) {
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("type", "agent_transferred");
                    ev.put("sessionId", s.id);
                    ev.put("sessionStatus", "ACTIVE");
                    ev.put("agent", Map.of("id", other.userId, "name", other.name));
                    ev.put("message", sys);
                    send(uc, ev);
                }
                List<Map<String, Object>> history = mergedHistoryForAgent(s.aiConversationId, s.userId, loadMessagesSafe(s.id));
                Map<String, Object> assigned = new LinkedHashMap<>();
                assigned.put("type", "session_assigned");
                assigned.put("session", sessionView(s));
                assigned.put("transferred", true);
                assigned.put("messages", history);
                send(other, assigned);
            } else {
                long now = System.currentTimeMillis();
                s.status = "WAITING";
                s.agentId = null;
                s.agentName = null;
                s.acceptedAt = null;
                s.updatedAt = now;
                try {
                    repo.requeueSession(s.id, now);
                } catch (Exception e) {
                    log.warn("会话退回队列失败：{}", e.getMessage());
                }
                waiting.add(s.id);
                ClientConn uc = userChannels.get(s.userId);
                if (uc != null) {
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("type", "agent_left");
                    ev.put("sessionId", s.id);
                    ev.put("sessionStatus", "WAITING");
                    ev.put("message", "人工客服暂时离线，正在为您重新分配客服，请稍候…");
                    send(uc, ev);
                }
            }
        }
    }

    /** 调用方需持有 this 锁 */
    private void closeLiveLocked(LiveSession s, String by, String reason) {
        if ("CLOSED".equals(s.status)) {
            return;
        }
        long now = System.currentTimeMillis();
        if ("WAITING".equals(s.status)) {
            waiting.remove(s.id);
        }
        Long prevAgent = s.agentId;
        s.status = "CLOSED";
        s.endedBy = by;
        s.closedAt = now;
        s.updatedAt = now;
        if (prevAgent != null) {
            Set<String> set = agentSessions.get(prevAgent);
            if (set != null) {
                set.remove(s.id);
            }
        }
        userSession.remove(s.userId, s.id);
        ScheduledFuture<?> f = pendingUserClose.remove(s.id);
        if (f != null) {
            f.cancel(false);
        }
        try {
            repo.closeSession(s.id, by, now);
        } catch (Exception e) {
            log.warn("关闭人工会话失败：{}", e.getMessage());
        }
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", "session_closed");
        ev.put("sessionId", s.id);
        ev.put("by", by);
        ev.put("reason", reason);
        ev.put("agentName", s.agentName);
        ev.put("closedAt", now);
        ClientConn uc = userChannels.get(s.userId);
        if (uc != null) {
            send(uc, ev);
        }
        ClientConn ac = prevAgent == null ? null : agentChannels.get(prevAgent);
        if (ac != null) {
            send(ac, ev);
        }
    }

    private void scheduleUserOfflineClose(String sessionId, Long userId) {
        ScheduledFuture<?> old = pendingUserClose.remove(sessionId);
        if (old != null) {
            old.cancel(false);
        }
        int grace = Math.max(5, props.getUserOfflineCloseSeconds());
        ScheduledFuture<?> f = timer.schedule(() -> {
            pendingUserClose.remove(sessionId);
            if (userChannels.containsKey(userId)) {
                return;
            }
            LiveSession s = sessions.get(sessionId);
            if (s == null || "CLOSED".equals(s.status)) {
                return;
            }
            synchronized (this) {
                if (userChannels.containsKey(userId)) {
                    return;
                }
                closeLiveLocked(s, "system", "用户长时间未重连，会话已结束");
                assignWaitingLocked();
            }
            notifyQueuePositions();
        }, grace, TimeUnit.SECONDS);
        pendingUserClose.put(sessionId, f);
    }

    // ==================== 状态推送 ====================

    /** 调用方需持有 this 锁 */
    private void broadcastStatsLocked() {
        for (ClientConn a : agentChannels.values()) {
            if (!a.agentOnline) {
                continue;
            }
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("type", "stats");
            ev.put("onlineAgents", agentChannels.size());
            ev.put("waitingCount", waiting.size());
            ev.put("myActiveCount", activeCountLocked(a.userId));
            ev.put("capacity", props.getAgentCapacity());
            send(a, ev);
        }
    }

    private void notifyQueuePositions() {
        List<String> snapshot;
        synchronized (this) {
            snapshot = new ArrayList<>(waiting);
        }
        for (int i = 0; i < snapshot.size(); i++) {
            String sid = snapshot.get(i);
            LiveSession s = sessions.get(sid);
            if (s == null || !"WAITING".equals(s.status)) {
                continue;
            }
            ClientConn uc = userChannels.get(s.userId);
            if (uc != null) {
                sendQueued(uc, s, i + 1);
            }
        }
    }

    private void sendQueued(ClientConn c, LiveSession s) {
        sendQueued(c, s, positionOf(s.id));
    }

    private void sendQueued(ClientConn c, LiveSession s, int position) {
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", "queued");
        ev.put("sessionId", s.id);
        ev.put("position", position);
        ev.put("waitingCount", waitingCount());
        ev.put("onlineAgents", agentChannels.size());
        ev.put("message", agentChannels.isEmpty()
                ? "当前暂无在线人工客服，已为您排队，客服上线后将自动接入"
                : "当前人工客服繁忙，已为您排队，请稍候");
        send(c, ev);
    }

    private void sendSessionResumed(ClientConn c, LiveSession s) {
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", "session_resumed");
        ev.put("sessionId", s.id);
        ev.put("session", sessionView(s));
        ev.put("messages", loadMessagesSafe(s.id));
        send(c, ev);
    }

    private void sendError(ClientConn c, String message) {
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", "error");
        ev.put("message", message);
        send(c, ev);
    }

    private void send(ClientConn c, Map<String, Object> ev) {
        if (c == null || c.channel == null || !c.channel.isActive()) {
            return;
        }
        try {
            c.channel.writeAndFlush(new TextWebSocketFrame(mapper.writeValueAsString(ev)));
        } catch (Exception e) {
            log.debug("WS 推送失败 userId={} err={}", c.userId, e.getMessage());
        }
    }

    // ==================== REST 视图 / 查询 ====================

    public Map<String, Object> overview(Long agentId) {
        Map<String, Object> data = new LinkedHashMap<>();
        int online;
        int waitingNow;
        int myActive;
        boolean onlineSelf;
        synchronized (this) {
            online = agentChannels.size();
            waitingNow = waiting.size();
            myActive = activeCountLocked(agentId);
            onlineSelf = agentChannels.containsKey(agentId);
        }
        data.put("agentId", agentId);
        data.put("agentName", repo.displayName(agentId));
        data.put("onlineAgents", online);
        data.put("waitingCount", waitingNow);
        data.put("myActiveCount", myActive);
        data.put("online", onlineSelf);
        data.put("capacity", props.getAgentCapacity());
        data.put("todayServed", repo.countTodayServed(agentId, startOfToday()));
        data.put("wsPort", props.getNetty().getPort());
        return data;
    }

    public List<Map<String, Object>> sessionsForAgent(Long agentId) {
        Map<String, Map<String, Object>> merged = new LinkedHashMap<>();
        for (LiveSession s : sessions.values()) {
            if (agentId.equals(s.agentId) && "ACTIVE".equals(s.status)) {
                merged.put(s.id, sessionView(s));
            }
        }
        for (Map<String, Object> row : repo.listSessionsByAgent(agentId, MAX_SESSIONS_PER_AGENT_VIEW)) {
            String id = String.valueOf(row.get("id"));
            merged.putIfAbsent(id, row);
        }
        List<Map<String, Object>> list = new ArrayList<>(merged.values());
        list.sort(Comparator
                .comparingInt((Map<String, Object> m) -> "ACTIVE".equals(m.get("status")) ? 0 : 1)
                .thenComparing(m -> -asLong(m.get("updatedAt"))));
        return list.size() > MAX_SESSIONS_PER_AGENT_VIEW
                ? new ArrayList<>(list.subList(0, MAX_SESSIONS_PER_AGENT_VIEW))
                : list;
    }

    public Map<String, Object> sessionDetailForAgent(Long agentId, String sessionId, boolean admin) {
        Map<String, Object> session = resolveSession(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("会话不存在");
        }
        Object owner = session.get("agentId");
        boolean owned = owner != null && String.valueOf(agentId).equals(String.valueOf(owner));
        if (!owned && !admin) {
            throw new SecurityException("无权查看该会话");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("session", session);
        Object aiConv = session.get("aiConversationId");
        Object uid = session.get("userId");
        data.put("messages", mergedHistoryForAgent(
                aiConv == null ? null : String.valueOf(aiConv),
                uid == null ? null : asLong(uid),
                loadMessagesSafe(sessionId)));
        return data;
    }

    public boolean closeByAgent(Long agentId, String sessionId) {
        LiveSession s = sessions.get(sessionId);
        if (s == null) {
            return false;
        }
        boolean closed = false;
        synchronized (this) {
            if ("ACTIVE".equals(s.status) && agentId.equals(s.agentId)) {
                closeLiveLocked(s, "agent", "客服已结束本次人工服务");
                closed = true;
                assignWaitingLocked();
                broadcastStatsLocked();
            }
        }
        if (closed) {
            notifyQueuePositions();
        }
        return closed;
    }

    /** 客户视角当前人工会话（含等待队列位置） */
    public Map<String, Object> currentForUser(Long userId) {
        LiveSession live = null;
        int position = 0;
        synchronized (this) {
            live = currentLiveOfUserLocked(userId);
            if (live != null && "WAITING".equals(live.status)) {
                int i = 1;
                for (String sid : waiting) {
                    if (sid.equals(live.id)) {
                        position = i;
                        break;
                    }
                    i++;
                }
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        if (live != null) {
            data.put("session", sessionView(live));
            data.put("messages", loadMessagesSafe(live.id));
            data.put("position", position);
            data.put("onlineAgents", agentChannels.size());
            data.put("waitingCount", waitingCount());
            return data;
        }
        Map<String, Object> row = repo.findLiveByUser(userId);
        if (row != null) {
            String id = String.valueOf(row.get("id"));
            data.put("session", row);
            data.put("messages", loadMessagesSafe(id));
            data.put("position", 0);
            data.put("onlineAgents", agentChannels.size());
            data.put("waitingCount", waitingCount());
            return data;
        }
        data.put("session", null);
        data.put("messages", List.of());
        return data;
    }

    public Map<String, Object> messagesForUser(Long userId, String sessionId) {
        Map<String, Object> session = resolveSession(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("会话不存在");
        }
        if (!String.valueOf(userId).equals(String.valueOf(session.get("userId")))) {
            throw new SecurityException("无权查看该会话");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("session", session);
        data.put("messages", loadMessagesSafe(sessionId));
        return data;
    }

    private Map<String, Object> resolveSession(String sessionId) {
        LiveSession live = sessionId == null ? null : sessions.get(sessionId);
        if (live != null) {
            return sessionView(live);
        }
        return repo.findSession(sessionId);
    }

    /** 调用方需持有 this 锁 */
    private LiveSession currentLiveOfUserLocked(Long userId) {
        String sid = userSession.get(userId);
        LiveSession s = sid == null ? null : sessions.get(sid);
        if (s != null && !"CLOSED".equals(s.status)) {
            return s;
        }
        for (LiveSession cand : sessions.values()) {
            if (userId.equals(cand.userId) && !"CLOSED".equals(cand.status)) {
                userSession.put(userId, cand.id);
                return cand;
            }
        }
        return null;
    }

    private int waitingCount() {
        synchronized (this) {
            return waiting.size();
        }
    }

    private int positionOf(String sessionId) {
        synchronized (this) {
            int i = 1;
            for (String sid : waiting) {
                if (sid.equals(sessionId)) {
                    return i;
                }
                i++;
            }
            return 1;
        }
    }

    // ==================== 工具方法 ====================

    private Map<String, Object> sessionView(LiveSession s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.id);
        m.put("userId", s.userId);
        m.put("userName", s.userName);
        m.put("agentId", s.agentId);
        m.put("agentName", s.agentName);
        m.put("aiConversationId", s.aiConversationId);
        m.put("status", s.status);
        m.put("question", s.question);
        m.put("lastMessage", s.lastMessage);
        m.put("messageCount", s.messageCount);
        m.put("endedBy", s.endedBy);
        m.put("createdAt", s.createdAt);
        m.put("acceptedAt", s.acceptedAt);
        m.put("closedAt", s.closedAt);
        m.put("updatedAt", s.updatedAt);
        return m;
    }

    private Map<String, Object> baseMessage(String sessionId, String from, Long senderId, String senderName,
                                            String content, long ts) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", System.nanoTime());
        m.put("sessionId", sessionId);
        m.put("from", from);
        m.put("senderId", senderId);
        m.put("senderName", senderName);
        m.put("content", content);
        m.put("createdAt", ts);
        m.put("time", ts);
        return m;
    }

    private Map<String, Object> addMessage(LiveSession s, String from, Long senderId, String senderName, String content) {
        Map<String, Object> msg = null;
        try {
            msg = repo.addMessage(s.id, from, senderId, senderName, content);
        } catch (Exception e) {
            log.warn("保存人工消息失败（仅内存可见）：{}", e.getMessage());
        }
        long now = System.currentTimeMillis();
        if (msg == null) {
            msg = baseMessage(s.id, from, senderId, senderName, content, now);
        }
        s.lastMessage = clip(content, 500);
        s.messageCount++;
        s.updatedAt = now;
        return msg;
    }

    private List<Map<String, Object>> loadMessagesSafe(String sessionId) {
        try {
            return repo.listMessages(sessionId);
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * 客服视角的完整会话历史：转人工前的 AI 问答历史（from=ai / user，带 aiHistory 标记）+ 人工客服消息。
     * 若人工会话首条客户消息与 AI 历史中的提问重复（同一句转人工提问），只保留 AI 历史中的那条。
     */
    private List<Map<String, Object>> mergedHistoryForAgent(String aiConversationId, Long userId,
                                                            List<Map<String, Object>> humanMessages) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<Map<String, Object>> ai = (aiConversationId == null || aiConversationId.isBlank() || userId == null)
                ? List.of() : repo.listAiHistory(aiConversationId, userId, 80);
        out.addAll(ai);
        Set<String> aiUserContents = new LinkedHashSet<>();
        for (Map<String, Object> m : ai) {
            if ("user".equals(String.valueOf(m.get("from")))) {
                aiUserContents.add(normalizeQuestion(m.get("content")));
            }
        }
        boolean firstUser = true;
        for (Map<String, Object> m : humanMessages) {
            if (firstUser && "user".equals(String.valueOf(m.get("from")))) {
                firstUser = false;
                if (aiUserContents.contains(normalizeQuestion(m.get("content")))) {
                    continue;
                }
            }
            out.add(m);
        }
        return out;
    }

    private static String normalizeQuestion(Object content) {
        String s = content == null ? "" : String.valueOf(content).trim();
        s = s.replaceAll("[（(]转人工[)）]\\s*$", "").trim();
        return s;
    }

    private Map<String, Object> event(String type, Map<String, Object> payload) {
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", type);
        ev.putAll(payload);
        return ev;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static String clip(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static long asLong(Object o) {
        if (o == null) {
            return 0L;
        }
        if (o instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(o));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static long startOfToday() {
        return LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    // ==================== 内部数据结构 ====================

    private static final class ClientConn {
        final Channel channel;
        final Long userId;
        final String name;
        final boolean agentRole;
        volatile boolean agentOnline;

        ClientConn(Channel channel, Long userId, String name, boolean agentRole) {
            this.channel = channel;
            this.userId = userId;
            this.name = name;
            this.agentRole = agentRole;
        }
    }

    private static final class LiveSession {
        final String id;
        final Long userId;
        final String userName;
        final String question;
        final String aiConversationId;
        final long createdAt;
        Long agentId;
        String agentName;
        String status;
        String lastMessage;
        int messageCount;
        String endedBy;
        Long acceptedAt;
        Long closedAt;
        long updatedAt;

        LiveSession(String id, Long userId, String userName, String question, String aiConversationId, long createdAt) {
            this.id = id;
            this.userId = userId;
            this.userName = userName;
            this.question = question;
            this.aiConversationId = aiConversationId;
            this.createdAt = createdAt;
            this.updatedAt = createdAt;
            this.status = "WAITING";
        }
    }
}
