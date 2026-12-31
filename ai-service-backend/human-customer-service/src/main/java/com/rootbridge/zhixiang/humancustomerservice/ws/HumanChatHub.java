package com.rootbridge.zhixiang.humancustomerservice.ws;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.humancustomerservice.config.HumanProperties;
import com.rootbridge.zhixiang.humancustomerservice.repo.HumanChatRepository;
import com.rootbridge.zhixiang.humancustomerservice.state.HumanSession;
import com.rootbridge.zhixiang.humancustomerservice.state.HumanStateStore;
import com.rootbridge.zhixiang.humancustomerservice.state.HumanStateStore.OnlineAgent;
import io.netty.channel.Channel;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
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
import java.util.function.Supplier;

/**
 * 人工客服实时会话核心（Netty WebSocket 事件 → 业务状态）。
 * <p>
 * 状态存储：排队队列、在线客服、进行中会话、接待上限全部以 <b>Redis</b> 为准（见 {@link HumanStateStore}），
 * 本实例内存只保留「本实例上的 WebSocket 连接」与少量定时任务；跨实例事件通过 Redis Pub/Sub 投递。
 * 这样支持多实例部署、实例异常后依据心跳 TTL 回收会话，以及服务重启后保留排队/进行中会话。
 * <p>
 * 规则：
 * <ul>
 *   <li>在线客服 = 已建立 WebSocket、发送了 {@code agent_online} 且所属实例心跳未过期的「人工客服」角色账号；</li>
 *   <li>客户在 AI 问答中触发「转人工」→ 前端的 WebSocket 发送 {@code transfer}；</li>
 *   <li>有在线且未满负载（每名客服并行会话上限，默认 10 个，可由超管在「系统设置」中修改）的客服时立即自动分配并通知双方；</li>
 *   <li>没有可用客服时进入 Redis 等待队列，客服上线 / 会话释放时按队列顺序自动接入；</li>
 *   <li>客服下线或心跳过期后，其进行中会话自动转给其他在线客服；无人可接则退回队列并通知客户；</li>
 *   <li>客户断开连接后保留 {@code human.user-offline-close-seconds} 秒宽限期，重连可恢复，超时自动结束。</li>
 * </ul>
 */
@Component
public class HumanChatHub implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(HumanChatHub.class);
    private static final int MAX_CONTENT = 2000;
    private static final int MAX_SESSIONS_PER_AGENT_VIEW = 50;

    /** 系统设置键：每名客服最多同时接待的客户数（human_setting.setting_key） */
    public static final String SETTING_KEY_AGENT_CAPACITY = "agent_capacity";
    public static final int MIN_AGENT_CAPACITY = 1;
    public static final int MAX_AGENT_CAPACITY = 100;

    private final HumanChatRepository repo;
    private final ObjectMapper mapper;
    private final HumanProperties props;
    private final HumanStateStore state;
    private final StringRedisTemplate redis;
    private final RedisMessageListenerContainer listenerContainer;

    /** 本实例标识：在线客服成员以 instanceId:agentId 记录，支持同账号多实例在线 */
    private final String instanceId = UUID.randomUUID().toString().replace("-", "").substring(0, 8);

    /** 本实例上的 WS 连接（内存，不跨实例） */
    private final Map<String, ClientConn> conns = new ConcurrentHashMap<>();
    private final Map<Long, ClientConn> userChannels = new ConcurrentHashMap<>();
    private final Map<Long, ClientConn> agentChannels = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> pendingUserClose = new ConcurrentHashMap<>();

    /** 每名客服最多同时接待的客户数：Redis human:chat:capacity 为准，本地仅作缓存 */
    private volatile int agentCapacity;
    private volatile boolean stopping = false;

    private final ScheduledExecutorService timer = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "human-chat-timer");
        t.setDaemon(true);
        return t;
    });

    public HumanChatHub(HumanChatRepository repo, ObjectMapper mapper, HumanProperties props,
                        HumanStateStore state, StringRedisTemplate redis,
                        RedisMessageListenerContainer listenerContainer) {
        this.repo = repo;
        this.mapper = mapper;
        this.props = props;
        this.state = state;
        this.redis = redis;
        this.listenerContainer = listenerContainer;
    }

    @PostConstruct
    public void init() {
        try {
            Integer saved = repo.loadIntSetting(SETTING_KEY_AGENT_CAPACITY);
            int initial = saved == null ? props.getAgentCapacity() : saved;
            agentCapacity = clampCapacity(initial);
            state.setCapacity(agentCapacity);
            log.info("人工客服接待上限（每名客服最多同时接待客户数）={}（来源：{}）",
                    agentCapacity, saved == null ? "配置默认值" : "数据库 human_setting");
        } catch (Exception e) {
            agentCapacity = clampCapacity(props.getAgentCapacity());
            log.warn("加载人工客服接待上限失败，使用默认值 {}：{}", agentCapacity, e.getMessage());
        }
        try {
            listenerContainer.addMessageListener(this, new ChannelTopic(HumanStateStore.EVENTS_CHANNEL));
        } catch (Exception e) {
            log.warn("订阅人工客服跨实例事件通道失败：{}", e.getMessage());
        }
        try {
            lockedRun(() -> {
                restoreOpenSessionsLocked();
                boolean changed = pruneOnlineAndRecoverLocked();
                reconcileQueueLocked();
                assignWaitingLocked();
                if (changed) {
                    broadcastStatsLocked();
                }
                notifyQueuePositionsLocked();
            });
        } catch (Exception e) {
            log.warn("初始化人工客服 Redis 状态失败：{}", e.getMessage());
        }
        long hb = Math.max(1000L, props.getOnlineHeartbeatMs());
        long wd = Math.max(1000L, props.getWatchdogIntervalMs());
        timer.scheduleWithFixedDelay(this::heartbeatTick, hb, hb, TimeUnit.MILLISECONDS);
        timer.scheduleWithFixedDelay(this::watchdogTick, wd, wd, TimeUnit.MILLISECONDS);
        log.info("人工客服实时状态已切换为 Redis（前缀 {}，实例 {}，实例内会话心跳 {}ms，在线 TTL {}ms，看门狗 {}ms）",
                HumanStateStore.KEY_PREFIX, instanceId, hb, props.getOnlineTtlMs(), wd);
    }

    @PreDestroy
    public void shutdown() {
        onServerStopping();
        timer.shutdownNow();
    }

    /**
     * 服务停机前释放本实例上的在线客服状态：标记本实例客服离线、把其进行中会话转接或退回队列。
     * 排队中的会话与在线状态都保留在 Redis，重启后用户重连可用 resume 恢复队列位次，客服重新上线即可继续接待。
     */
    public void onServerStopping() {
        if (stopping) {
            return;
        }
        stopping = true;
        try {
            lockedRun(() -> {
                for (Long aid : new ArrayList<>(agentChannels.keySet())) {
                    ClientConn c = agentChannels.remove(aid);
                    if (c != null) {
                        c.agentOnline = false;
                    }
                    state.removeAgentOnline(instanceId, aid);
                    if (!state.isAgentOnline(aid, System.currentTimeMillis())) {
                        requeueAgentSessionsLocked(aid);
                    }
                }
                broadcastStatsLocked();
                assignWaitingLocked();
                notifyQueuePositionsLocked();
            });
        } catch (Exception e) {
            log.warn("停机释放人工客服在线状态失败：{}", e.getMessage());
        }
    }

    private static int clampCapacity(int value) {
        return Math.max(MIN_AGENT_CAPACITY, Math.min(MAX_AGENT_CAPACITY, value));
    }

    // ==================== 分布式锁封装（所有状态读写都经由此处） ====================

    private <T> T locked(Supplier<T> action) {
        return state.withLock(() -> {
            refreshCapacityLocked();
            return action.get();
        });
    }

    private void lockedRun(Runnable action) {
        state.withLock(() -> {
            refreshCapacityLocked();
            action.run();
            return null;
        });
    }

    private void refreshCapacityLocked() {
        Integer c = state.getCapacity();
        if (c != null) {
            agentCapacity = clampCapacity(c);
        }
    }

    /** 当前生效的每名客服最多同时接待客户数 */
    public int getAgentCapacity() {
        refreshCapacityQuietly();
        return agentCapacity;
    }

    private void refreshCapacityQuietly() {
        try {
            Integer c = state.getCapacity();
            if (c != null) {
                agentCapacity = clampCapacity(c);
            }
        } catch (Exception ignore) {
            // 使用本地缓存值
        }
    }

    /**
     * 修改接待上限：校验范围 → 持久化到 human_setting → 写入 Redis 并广播给在线客服 → 立即尝试把排队客户分配给有余额的客服。
     * @return 实际生效的值
     */
    public int updateAgentCapacity(int requested, Long operatorId) {
        int value = clampCapacity(requested);
        repo.saveIntSetting(SETTING_KEY_AGENT_CAPACITY, value, operatorId, System.currentTimeMillis());
        lockedRun(() -> {
            agentCapacity = value;
            state.setCapacity(value);
            broadcastStatsLocked();
            assignWaitingLocked();
            notifyQueuePositionsLocked();
        });
        log.info("人工客服接待上限已更新为 {}（操作人 userId={}）", value, operatorId);
        return value;
    }

    // ==================== 定时任务：在线心跳 / 看门狗 ====================

    /** 刷新本实例在线客服的 Redis 在线状态（TTL 续期） */
    private void heartbeatTick() {
        if (stopping) {
            return;
        }
        long ttl = Math.max(2000L, props.getOnlineTtlMs());
        Set<Long> onlineIds = new LinkedHashSet<>();
        for (ClientConn c : agentChannels.values()) {
            if (c.agentOnline) {
                onlineIds.add(c.userId);
            }
        }
        if (onlineIds.isEmpty()) {
            return;
        }
        try {
            lockedRun(() -> {
                for (Long aid : onlineIds) {
                    ClientConn c = agentChannels.get(aid);
                    if (c != null && c.agentOnline) {
                        state.setAgentOnline(instanceId, c.userId, c.name, ttl);
                    }
                }
            });
        } catch (Exception e) {
            log.debug("刷新人工客服在线心跳失败：{}", e.getMessage());
        }
    }

    /** 看门狗：清理过期在线状态、回收离线客服的进行中会话、修复排队队列并尝试重新分配 */
    private void watchdogTick() {
        if (stopping) {
            return;
        }
        try {
            lockedRun(() -> {
                boolean changed = pruneOnlineAndRecoverLocked();
                reconcileQueueLocked();
                assignWaitingLocked();
                if (changed) {
                    broadcastStatsLocked();
                    notifyQueuePositionsLocked();
                }
            });
        } catch (Exception e) {
            log.debug("人工客服看门狗执行失败：{}", e.getMessage());
        }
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

        int onlineN = 0;
        int waitingN = 0;
        try {
            int[] counts = locked(() -> {
                state.markUserPresent(userId, Math.max(5L, props.getUserOfflineCloseSeconds()));
                long now = System.currentTimeMillis();
                return new int[]{state.onlineAgents(now).size(), state.queueSize()};
            });
            onlineN = counts[0];
            waitingN = counts[1];
        } catch (Exception e) {
            log.debug("读取人工客服在线/排队人数失败：{}", e.getMessage());
        }

        Map<String, Object> hello = new LinkedHashMap<>();
        hello.put("type", "hello");
        hello.put("userId", userId);
        hello.put("name", name);
        hello.put("canAgent", conn.agentRole);
        hello.put("onlineAgents", onlineN);
        hello.put("waitingCount", waitingN);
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
        if (conn == null || stopping) {
            return;
        }
        try {
            lockedRun(() -> {
                if (agentChannels.remove(conn.userId, conn)) {
                    conn.agentOnline = false;
                    long now = System.currentTimeMillis();
                    state.removeAgentOnline(instanceId, conn.userId);
                    if (!state.isAgentOnline(conn.userId, now)) {
                        requeueAgentSessionsLocked(conn.userId);
                    }
                    broadcastStatsLocked();
                    assignWaitingLocked();
                    notifyQueuePositionsLocked();
                }

                boolean latestUserConn = userChannels.remove(conn.userId, conn);
                if (!latestUserConn) {
                    return;
                }
                String sid = state.getUserSessionId(conn.userId);
                HumanSession s = sid == null ? null : state.findSession(sid);
                if (s == null || !conn.userId.equals(s.userId)) {
                    return;
                }
                if ("WAITING".equals(s.status)) {
                    closeLiveLocked(s, "system", "用户已离线，已取消排队");
                    assignWaitingLocked();
                    notifyQueuePositionsLocked();
                } else if ("ACTIVE".equals(s.status)) {
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("type", "user_offline");
                    ev.put("sessionId", s.id);
                    ev.put("graceSeconds", props.getUserOfflineCloseSeconds());
                    ev.put("message", "用户连接已断开，正在等待重连…");
                    sendToAgent(s.agentId, ev);
                    scheduleUserOfflineClose(s.id, conn.userId);
                }
            });
        } catch (Exception e) {
            log.warn("处理 WS 断开失败 userId={} err={}", conn.userId, e.getMessage());
            userChannels.remove(conn.userId, conn);
            if (conn.agentOnline) {
                agentChannels.remove(conn.userId, conn);
                conn.agentOnline = false;
            }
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
        final String q = question;
        final String aiConversationId = aiConv;
        lockedRun(() -> {
            HumanSession existing = currentLiveOfUserLocked(c.userId);
            if (existing != null && "ACTIVE".equals(existing.status)) {
                sendSessionResumed(c, existing);
                return;
            }
            if (existing != null && "WAITING".equals(existing.status)) {
                sendQueuedLocked(c, existing);
                return;
            }

            long now = System.currentTimeMillis();
            String id = "hs" + UUID.randomUUID().toString().replace("-", "");
            HumanSession s = new HumanSession(id, c.userId, c.name, q, aiConversationId, now);
            state.addLive(id);
            state.setUserSession(c.userId, id);
            state.enqueueWaiting(id);
            try {
                state.saveSession(s);
                repo.saveSession(id, c.userId, c.name, aiConversationId, q, now);
            } catch (Exception e) {
                log.warn("保存人工会话失败：{}", e.getMessage());
            }
            Map<String, Object> first = addMessage(s, "user", c.userId, c.name, q);
            send(c, event("message", first));

            assignWaitingLocked();
            if ("WAITING".equals(s.status)) {
                sendQueuedLocked(c, s);
            }
            notifyQueuePositionsLocked();
        });
    }

    private void handleResume(ClientConn c, JsonNode node) {
        String sid = text(node, "sessionId");
        lockedRun(() -> {
            HumanSession s = null;
            if (sid != null && !sid.isBlank()) {
                s = state.findSession(sid);
            }
            if (s == null) {
                String cur = state.getUserSessionId(c.userId);
                s = cur == null ? null : state.findSession(cur);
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
            state.setUserSession(c.userId, s.id);
            state.markUserPresent(c.userId, Math.max(5L, props.getUserOfflineCloseSeconds()));
            ScheduledFuture<?> f = pendingUserClose.remove(s.id);
            if (f != null) {
                f.cancel(false);
            }
            if ("ACTIVE".equals(s.status)) {
                sendSessionResumed(c, s);
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("type", "user_online");
                ev.put("sessionId", s.id);
                ev.put("message", "用户已重新连接");
                sendToAgent(s.agentId, ev);
            } else {
                sendQueuedLocked(c, s);
            }
        });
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
        final String textContent = content;
        lockedRun(() -> {
            String sid = state.getUserSessionId(c.userId);
            HumanSession s = sid == null ? null : state.findSession(sid);
            if (s == null || !"ACTIVE".equals(s.status) || !c.userId.equals(s.userId)) {
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("type", "error");
                ev.put("code", "NO_SESSION");
                ev.put("message", "当前没有进行中的人工会话，请先发起转人工");
                send(c, ev);
                return;
            }
            Map<String, Object> msg = addMessage(s, "user", c.userId, c.name, textContent);
            send(c, event("message", msg));
            sendToAgent(s.agentId, event("message", msg));
        });
    }

    private void handleAgentMessage(ClientConn c, JsonNode node, String content) {
        String sid = text(node, "sessionId");
        lockedRun(() -> {
            HumanSession s = sid == null ? null : state.findSession(sid);
            if (s == null || !"ACTIVE".equals(s.status) || !c.userId.equals(s.agentId)) {
                sendError(c, "会话不存在或已结束");
                return;
            }
            Map<String, Object> msg = addMessage(s, "agent", c.userId, c.name, content);
            send(c, event("message", msg));
            sendToUser(s.userId, event("message", msg));
        });
    }

    private void handleCancel(ClientConn c) {
        closeCurrentByUser(c, "已取消转人工");
    }

    private void handleCustomerEnd(ClientConn c) {
        closeCurrentByUser(c, "用户已结束本次人工服务");
    }

    private void closeCurrentByUser(ClientConn c, String reason) {
        lockedRun(() -> {
            String sid = state.getUserSessionId(c.userId);
            HumanSession s = sid == null ? null : state.findSession(sid);
            if (s != null && !"CLOSED".equals(s.status) && c.userId.equals(s.userId)) {
                closeLiveLocked(s, "user", reason);
                assignWaitingLocked();
                notifyQueuePositionsLocked();
            }
        });
    }

    // ==================== 客服侧逻辑 ====================

    private void handleAgentOnline(ClientConn c) {
        if (!c.agentRole) {
            sendError(c, "当前账号不是人工客服角色，无法上线接待");
            return;
        }
        lockedRun(() -> {
            agentChannels.put(c.userId, c);
            c.agentOnline = true;
            state.setAgentOnline(instanceId, c.userId, c.name, Math.max(2000L, props.getOnlineTtlMs()));
            send(c, agentStateEvent(true));
            broadcastStatsLocked();
            assignWaitingLocked();
            notifyQueuePositionsLocked();
        });
    }

    private void handleAgentOffline(ClientConn c) {
        lockedRun(() -> {
            boolean changed = agentChannels.remove(c.userId, c);
            c.agentOnline = false;
            long now = System.currentTimeMillis();
            state.removeAgentOnline(instanceId, c.userId);
            if (changed) {
                if (!state.isAgentOnline(c.userId, now)) {
                    requeueAgentSessionsLocked(c.userId);
                }
                broadcastStatsLocked();
                assignWaitingLocked();
                notifyQueuePositionsLocked();
            }
            send(c, agentStateEvent(false));
        });
    }

    private Map<String, Object> agentStateEvent(boolean online) {
        long now = System.currentTimeMillis();
        Map<String, Object> stateEv = new LinkedHashMap<>();
        stateEv.put("type", "agent_state");
        stateEv.put("online", online);
        stateEv.put("onlineAgents", state.onlineAgents(now).size());
        stateEv.put("waitingCount", state.queueSize());
        stateEv.put("capacity", agentCapacity);
        return stateEv;
    }

    private void handleAgentClose(ClientConn c, JsonNode node) {
        if (!c.agentRole) {
            sendError(c, "当前账号不是人工客服角色");
            return;
        }
        String sid = text(node, "sessionId");
        locked(() -> {
            HumanSession s = sid == null ? null : state.findSession(sid);
            if (s != null && "ACTIVE".equals(s.status) && c.userId.equals(s.agentId)) {
                closeLiveLocked(s, "agent", "客服已结束本次人工服务");
                assignWaitingLocked();
                broadcastStatsLocked();
                notifyQueuePositionsLocked();
                return Boolean.TRUE;
            }
            sendError(c, "会话不存在或已结束");
            return Boolean.FALSE;
        });
    }

    // ==================== 分配与队列（均在分布式锁内调用） ====================

    private void assignWaitingLocked() {
        while (true) {
            String sid = state.queueHead();
            if (sid == null) {
                break;
            }
            HumanSession s = state.findSession(sid);
            if (s == null || !"WAITING".equals(s.status)) {
                state.removeFromQueue(sid);
                continue;
            }
            OnlineAgent agent = pickAgentLocked();
            if (agent == null) {
                break;
            }
            state.removeFromQueue(sid);
            doAssignLocked(s, agent);
        }
    }

    /** 选在线、未满负载且当前会话数最少的客服（同负载时选最久未被分配的） */
    private OnlineAgent pickAgentLocked() {
        OnlineAgent best = null;
        int bestLoad = Integer.MAX_VALUE;
        long bestTs = Long.MAX_VALUE;
        long now = System.currentTimeMillis();
        for (OnlineAgent a : state.onlineAgents(now)) {
            int load = activeCountLocked(a.agentId());
            if (load >= Math.max(1, agentCapacity)) {
                continue;
            }
            long ts = state.getLastAssign(a.agentId());
            if (load < bestLoad || (load == bestLoad && ts < bestTs)) {
                best = a;
                bestLoad = load;
                bestTs = ts;
            }
        }
        return best;
    }

    private int activeCountLocked(long agentId) {
        int n = 0;
        for (String sid : new ArrayList<>(state.agentSessionIds(agentId))) {
            HumanSession s = state.findSession(sid);
            if (s != null && "ACTIVE".equals(s.status) && Long.valueOf(agentId).equals(s.agentId)) {
                n++;
            } else {
                state.removeAgentSession(agentId, sid);
            }
        }
        return n;
    }

    private void doAssignLocked(HumanSession s, OnlineAgent agent) {
        long now = System.currentTimeMillis();
        s.agentId = agent.agentId();
        s.agentName = agent.name();
        s.status = "ACTIVE";
        s.acceptedAt = now;
        s.updatedAt = now;
        state.addAgentSession(agent.agentId(), s.id);
        state.setLastAssign(agent.agentId(), now);
        state.removeFromQueue(s.id);
        state.saveSession(s);
        try {
            repo.assignSession(s.id, agent.agentId(), agent.name(), now);
        } catch (Exception e) {
            log.warn("更新会话分配失败：{}", e.getMessage());
        }

        Map<String, Object> sys = addMessage(s, "system", null, null,
                "客服「" + agent.name() + "」已接入本次人工服务");
        Map<String, Object> greet = addMessage(s, "agent", agent.agentId(), agent.name(),
                "您好，我是人工客服「" + agent.name() + "」，已了解您的问题，马上为您处理～");

        Map<String, Object> joined = new LinkedHashMap<>();
        joined.put("type", "agent_joined");
        joined.put("sessionId", s.id);
        joined.put("agent", Map.of("id", agent.agentId(), "name", agent.name()));
        joined.put("status", "ACTIVE");
        joined.put("acceptedAt", now);
        joined.put("messages", List.of(sys, greet));
        sendToUser(s.userId, joined);

        List<Map<String, Object>> history = mergedHistoryForAgent(s.aiConversationId, s.userId, loadMessagesSafe(s.id));
        if (history.isEmpty()) {
            Map<String, Object> q = baseMessage(s.id, "user", s.userId, s.userName, s.question, s.createdAt);
            history = List.of(q, sys, greet);
        }
        Map<String, Object> assigned = new LinkedHashMap<>();
        assigned.put("type", "session_assigned");
        assigned.put("session", sessionView(s));
        assigned.put("messages", history);
        sendToAgent(agent.agentId(), assigned);
        broadcastStatsLocked();
        log.info("转人工已自动分配：session={} user={} -> agent={}（实例 {}）", s.id, s.userId, agent.agentId(), instanceId);
    }

    private void requeueAgentSessionsLocked(long agentId) {
        for (String sid : new ArrayList<>(state.agentSessionIds(agentId))) {
            HumanSession s = state.findSession(sid);
            if (s == null || !"ACTIVE".equals(s.status) || !Long.valueOf(agentId).equals(s.agentId)) {
                state.removeAgentSession(agentId, sid);
                continue;
            }
            requeueOrTransferLocked(s, agentId);
        }
    }

    /**
     * 把某个离线客服的进行中会话优先转给其他在线客服；无人可接则退回 Redis 等待队列并通知客户。
     * 调用方需持有分布式锁（不负责广播统计，由调用方统一广播）。
     */
    private void requeueOrTransferLocked(HumanSession s, Long offlineAgentId) {
        state.removeAgentSession(offlineAgentId, s.id);
        long now = System.currentTimeMillis();
        OnlineAgent other = pickAgentLocked();
        if (other != null && (offlineAgentId == null || other.agentId() != offlineAgentId)) {
            s.agentId = other.agentId();
            s.agentName = other.name();
            s.status = "ACTIVE";
            s.acceptedAt = now;
            s.updatedAt = now;
            state.addAgentSession(other.agentId(), s.id);
            state.setLastAssign(other.agentId(), now);
            state.saveSession(s);
            try {
                repo.assignSession(s.id, other.agentId(), other.name(), now);
            } catch (Exception e) {
                log.warn("转接会话失败：{}", e.getMessage());
            }
            Map<String, Object> sys = addMessage(s, "system", null, null,
                    "原客服已离线，已为您转接客服「" + other.name() + "」");
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("type", "agent_transferred");
            ev.put("sessionId", s.id);
            ev.put("sessionStatus", "ACTIVE");
            ev.put("agent", Map.of("id", other.agentId(), "name", other.name()));
            ev.put("message", sys);
            sendToUser(s.userId, ev);

            List<Map<String, Object>> history = mergedHistoryForAgent(s.aiConversationId, s.userId, loadMessagesSafe(s.id));
            Map<String, Object> assigned = new LinkedHashMap<>();
            assigned.put("type", "session_assigned");
            assigned.put("session", sessionView(s));
            assigned.put("transferred", true);
            assigned.put("messages", history);
            sendToAgent(other.agentId(), assigned);
            log.info("客服离线，会话已转接：session={} {} -> {}", s.id, offlineAgentId, other.agentId());
        } else {
            s.status = "WAITING";
            s.agentId = null;
            s.agentName = null;
            s.acceptedAt = null;
            s.updatedAt = now;
            state.saveSession(s);
            state.enqueueWaiting(s.id);
            try {
                repo.requeueSession(s.id, now);
            } catch (Exception e) {
                log.warn("会话退回队列失败：{}", e.getMessage());
            }
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("type", "agent_left");
            ev.put("sessionId", s.id);
            ev.put("sessionStatus", "WAITING");
            ev.put("message", "人工客服暂时离线，正在为您重新分配客服，请稍候…");
            sendToUser(s.userId, ev);
            log.info("客服离线且无其他可用客服，会话退回队列：session={} 原客服={}", s.id, offlineAgentId);
        }
    }

    private void closeLiveLocked(HumanSession s, String by, String reason) {
        if ("CLOSED".equals(s.status)) {
            return;
        }
        long now = System.currentTimeMillis();
        state.removeFromQueue(s.id);
        Long prevAgent = s.agentId;
        s.status = "CLOSED";
        s.endedBy = by;
        s.closedAt = now;
        s.updatedAt = now;
        state.removeAgentSession(prevAgent, s.id);
        state.clearUserSession(s.userId, s.id);
        ScheduledFuture<?> f = pendingUserClose.remove(s.id);
        if (f != null) {
            f.cancel(false);
        }
        try {
            repo.closeSession(s.id, by, now);
        } catch (Exception e) {
            log.warn("关闭人工会话失败：{}", e.getMessage());
        }
        state.removeLive(s.id);
        state.removeSession(s.id);
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", "session_closed");
        ev.put("sessionId", s.id);
        ev.put("by", by);
        ev.put("reason", reason);
        ev.put("agentName", s.agentName);
        ev.put("closedAt", now);
        sendToUser(s.userId, ev);
        if (prevAgent != null) {
            sendToAgent(prevAgent, ev);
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
            if (stopping || userChannels.containsKey(userId)) {
                return;
            }
            try {
                lockedRun(() -> {
                    if (stopping || userChannels.containsKey(userId) || state.isUserPresent(userId)) {
                        return;
                    }
                    HumanSession s = state.findSession(sessionId);
                    if (s == null || "CLOSED".equals(s.status)) {
                        return;
                    }
                    closeLiveLocked(s, "system", "用户长时间未重连，会话已结束");
                    assignWaitingLocked();
                    notifyQueuePositionsLocked();
                });
            } catch (Exception e) {
                log.warn("用户离线超时关闭会话失败 sessionId={} err={}", sessionId, e.getMessage());
            }
        }, grace, TimeUnit.SECONDS);
        pendingUserClose.put(sessionId, f);
    }

    // ==================== 看门狗与恢复逻辑（均需持有分布式锁） ====================

    /** 服务端启动时，把数据库中遗留的 WAITING/ACTIVE 会话恢复到 Redis（Redis 中已存在的以 Redis 为准） */
    private void restoreOpenSessionsLocked() {
        List<Map<String, Object>> rows;
        try {
            rows = repo.listOpenSessions();
        } catch (Exception e) {
            log.warn("读取遗留人工会话失败：{}", e.getMessage());
            return;
        }
        int restored = 0;
        for (Map<String, Object> row : rows) {
            HumanSession s = fromRow(row);
            if (s.id == null || s.userId == null) {
                continue;
            }
            if (state.findSession(s.id) != null) {
                continue;
            }
            state.saveSession(s);
            state.addLive(s.id);
            state.setUserSession(s.userId, s.id);
            if ("WAITING".equals(s.status)) {
                state.enqueueWaiting(s.id);
            } else if ("ACTIVE".equals(s.status) && s.agentId != null) {
                state.addAgentSession(s.agentId, s.id);
            }
            restored++;
        }
        if (restored > 0) {
            log.info("已从数据库恢复 {} 个人工会话到 Redis（WAITING/ACTIVE）", restored);
        }
    }

    /**
     * 清理过期在线客服并回收其进行中会话；同时清理已丢失会话的索引。
     * @return 是否有状态变更（需要广播 stats / 队列位次）
     */
    private boolean pruneOnlineAndRecoverLocked() {
        long now = System.currentTimeMillis();
        List<OnlineAgent> agents = state.onlineAgents(now);
        Set<Long> onlineIds = new LinkedHashSet<>();
        for (OnlineAgent a : agents) {
            onlineIds.add(a.agentId());
        }
        boolean changed = false;
        for (String sid : new ArrayList<>(state.liveSessionIds())) {
            HumanSession s = state.findSession(sid);
            if (s == null) {
                state.removeLive(sid);
                state.removeFromQueue(sid);
                continue;
            }
            if ("ACTIVE".equals(s.status)) {
                if (s.agentId == null || !onlineIds.contains(s.agentId)) {
                    log.info("看门狗检测到离线客服的进行中会话，自动回收：session={} 离线客服={}", s.id, s.agentId);
                    requeueOrTransferLocked(s, s.agentId);
                    changed = true;
                }
            } else if (!"WAITING".equals(s.status)) {
                state.removeLive(sid);
                state.removeFromQueue(sid);
                state.removeAgentSession(s.agentId, sid);
                state.removeSession(sid);
            }
        }
        return changed;
    }

    /** 修复排队队列：去掉不存在/非 WAITING 的项并去重，补上遗漏的 WAITING 会话（保持先来先服务） */
    private void reconcileQueueLocked() {
        List<String> current = state.queueIds();
        LinkedHashSet<String> valid = new LinkedHashSet<>();
        for (String sid : current) {
            HumanSession s = state.findSession(sid);
            if (s != null && "WAITING".equals(s.status)) {
                valid.add(sid);
            }
        }
        for (String sid : state.liveSessionIds()) {
            if (valid.contains(sid)) {
                continue;
            }
            HumanSession s = state.findSession(sid);
            if (s != null && "WAITING".equals(s.status)) {
                valid.add(sid);
            }
        }
        List<String> rebuilt = new ArrayList<>(valid);
        if (!rebuilt.equals(current)) {
            state.rewriteQueue(rebuilt);
        }
    }

    // ==================== 跨实例事件（Redis Pub/Sub） ====================

    private void sendToUser(Long userId, Map<String, Object> ev) {
        if (userId == null) {
            return;
        }
        ClientConn c = userChannels.get(userId);
        if (c != null && c.channel != null && c.channel.isActive()) {
            send(c, ev);
            return;
        }
        publishDeliver("user", userId, ev);
    }

    private void sendToAgent(Long agentId, Map<String, Object> ev) {
        if (agentId == null) {
            return;
        }
        ClientConn c = agentChannels.get(agentId);
        if (c != null && c.channel != null && c.channel.isActive()) {
            send(c, ev);
            return;
        }
        publishDeliver("agent", agentId, ev);
    }

    private void publishDeliver(String target, long targetId, Map<String, Object> ev) {
        try {
            Map<String, Object> env = new LinkedHashMap<>();
            env.put("kind", "deliver");
            env.put("target", target);
            env.put("targetId", targetId);
            env.put("event", ev);
            redis.convertAndSend(HumanStateStore.EVENTS_CHANNEL, mapper.writeValueAsString(env));
        } catch (Exception e) {
            log.debug("发布跨实例事件失败 target={} id={} err={}", target, targetId, e.getMessage());
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String body = new String(message.getBody(), StandardCharsets.UTF_8);
            JsonNode node = mapper.readTree(body);
            if (!"deliver".equals(node.path("kind").asText())) {
                return;
            }
            String target = node.path("target").asText();
            long targetId = node.path("targetId").asLong(0);
            JsonNode evNode = node.get("event");
            if (targetId <= 0 || evNode == null) {
                return;
            }
            Map<String, Object> ev = mapper.convertValue(evNode, new TypeReference<LinkedHashMap<String, Object>>() {
            });
            ClientConn c = "user".equals(target) ? userChannels.get(targetId)
                    : "agent".equals(target) ? agentChannels.get(targetId) : null;
            if (c != null) {
                send(c, ev);
            }
        } catch (Exception e) {
            log.debug("处理跨实例事件失败：{}", e.getMessage());
        }
    }

    // ==================== 状态推送（需持有分布式锁） ====================

    private void broadcastStatsLocked() {
        long now = System.currentTimeMillis();
        List<OnlineAgent> agents = state.onlineAgents(now);
        int onlineN = agents.size();
        int waitingN = state.queueSize();
        for (OnlineAgent a : agents) {
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("type", "stats");
            ev.put("onlineAgents", onlineN);
            ev.put("waitingCount", waitingN);
            ev.put("myActiveCount", activeCountLocked(a.agentId()));
            ev.put("capacity", agentCapacity);
            sendToAgent(a.agentId(), ev);
        }
    }

    private void notifyQueuePositionsLocked() {
        List<String> ids = state.queueIds();
        if (ids.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        int onlineN = state.onlineAgents(now).size();
        int waitingN = ids.size();
        for (int i = 0; i < ids.size(); i++) {
            String sid = ids.get(i);
            HumanSession s = state.findSession(sid);
            if (s == null || !"WAITING".equals(s.status)) {
                continue;
            }
            sendToUser(s.userId, queuedEvent(s, i + 1, waitingN, onlineN));
        }
    }

    private void sendQueuedLocked(ClientConn c, HumanSession s) {
        long now = System.currentTimeMillis();
        send(c, queuedEvent(s, state.queuePosition(s.id), state.queueSize(), state.onlineAgents(now).size()));
    }

    private Map<String, Object> queuedEvent(HumanSession s, int position, int waitingN, int onlineN) {
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", "queued");
        ev.put("sessionId", s.id);
        ev.put("position", position);
        ev.put("waitingCount", waitingN);
        ev.put("onlineAgents", onlineN);
        ev.put("message", onlineN == 0
                ? "当前暂无在线人工客服，已为您排队，客服上线后将自动接入"
                : "当前人工客服繁忙，已为您排队，请稍候");
        return ev;
    }

    private void sendSessionResumed(ClientConn c, HumanSession s) {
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
        return locked(() -> {
            long now = System.currentTimeMillis();
            List<OnlineAgent> agents = state.onlineAgents(now);
            boolean onlineSelf = agents.stream().anyMatch(a -> a.agentId() == agentId.longValue());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("agentId", agentId);
            data.put("agentName", repo.displayName(agentId));
            data.put("onlineAgents", agents.size());
            data.put("waitingCount", state.queueSize());
            data.put("myActiveCount", activeCountLocked(agentId));
            data.put("online", onlineSelf);
            data.put("capacity", agentCapacity);
            data.put("todayServed", repo.countTodayServed(agentId, startOfToday()));
            data.put("wsPort", props.getNetty().getPort());
            return data;
        });
    }

    public List<Map<String, Object>> sessionsForAgent(Long agentId) {
        return locked(() -> {
            Map<String, Map<String, Object>> merged = new LinkedHashMap<>();
            for (String sid : new ArrayList<>(state.agentSessionIds(agentId))) {
                HumanSession s = state.findSession(sid);
                if (s != null && "ACTIVE".equals(s.status) && agentId.equals(s.agentId)) {
                    merged.put(s.id, sessionView(s));
                } else {
                    state.removeAgentSession(agentId, sid);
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
        });
    }

    public Map<String, Object> sessionDetailForAgent(Long agentId, String sessionId, boolean admin) {
        return locked(() -> {
            Map<String, Object> session = resolveSessionLocked(sessionId);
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
        });
    }

    public boolean closeByAgent(Long agentId, String sessionId) {
        return locked(() -> {
            HumanSession s = state.findSession(sessionId);
            if (s == null) {
                return Boolean.FALSE;
            }
            if ("ACTIVE".equals(s.status) && agentId.equals(s.agentId)) {
                closeLiveLocked(s, "agent", "客服已结束本次人工服务");
                assignWaitingLocked();
                broadcastStatsLocked();
                notifyQueuePositionsLocked();
                return Boolean.TRUE;
            }
            return Boolean.FALSE;
        });
    }

    /** 客户视角当前人工会话（含等待队列位置） */
    public Map<String, Object> currentForUser(Long userId) {
        return locked(() -> {
            long now = System.currentTimeMillis();
            int onlineN = state.onlineAgents(now).size();
            int waitingN = state.queueSize();
            HumanSession live = currentLiveOfUserLocked(userId);
            Map<String, Object> data = new LinkedHashMap<>();
            if (live != null) {
                data.put("session", sessionView(live));
                data.put("messages", loadMessagesSafe(live.id));
                data.put("position", "WAITING".equals(live.status) ? state.queuePosition(live.id) : 0);
                data.put("onlineAgents", onlineN);
                data.put("waitingCount", waitingN);
                return data;
            }
            Map<String, Object> row = repo.findLiveByUser(userId);
            if (row != null) {
                String id = String.valueOf(row.get("id"));
                data.put("session", row);
                data.put("messages", loadMessagesSafe(id));
                data.put("position", 0);
                data.put("onlineAgents", onlineN);
                data.put("waitingCount", waitingN);
                return data;
            }
            data.put("session", null);
            data.put("messages", List.of());
            return data;
        });
    }

    public Map<String, Object> messagesForUser(Long userId, String sessionId) {
        return locked(() -> {
            Map<String, Object> session = resolveSessionLocked(sessionId);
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
        });
    }

    private Map<String, Object> resolveSessionLocked(String sessionId) {
        HumanSession live = sessionId == null ? null : state.findSession(sessionId);
        if (live != null) {
            return sessionView(live);
        }
        return repo.findSession(sessionId);
    }

    private HumanSession currentLiveOfUserLocked(Long userId) {
        String sid = state.getUserSessionId(userId);
        HumanSession s = sid == null ? null : state.findSession(sid);
        if (s != null && !"CLOSED".equals(s.status)) {
            return s;
        }
        for (String candId : state.liveSessionIds()) {
            HumanSession cand = state.findSession(candId);
            if (cand != null && userId.equals(cand.userId) && !"CLOSED".equals(cand.status)) {
                state.setUserSession(userId, cand.id);
                return cand;
            }
        }
        return null;
    }

    // ==================== 工具方法 ====================

    private Map<String, Object> sessionView(HumanSession s) {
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

    private Map<String, Object> addMessage(HumanSession s, String from, Long senderId, String senderName, String content) {
        Map<String, Object> msg = null;
        try {
            msg = repo.addMessage(s.id, from, senderId, senderName, content);
        } catch (Exception e) {
            log.warn("保存人工消息失败（仅会话状态可见）：{}", e.getMessage());
        }
        long now = System.currentTimeMillis();
        if (msg == null) {
            msg = baseMessage(s.id, from, senderId, senderName, content, now);
        }
        s.lastMessage = clip(content, 500);
        s.messageCount++;
        s.updatedAt = now;
        try {
            state.saveSession(s);
        } catch (Exception e) {
            log.warn("更新会话状态失败：{}", e.getMessage());
        }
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

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Long nullableLong(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long asLong(Object o) {
        if (o == null) {
            return 0L;
        }
        if (o instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static HumanSession fromRow(Map<String, Object> row) {
        HumanSession s = new HumanSession();
        s.id = str(row.get("id"));
        s.userId = nullableLong(row.get("userId"));
        s.userName = str(row.get("userName"));
        s.agentId = nullableLong(row.get("agentId"));
        s.agentName = str(row.get("agentName"));
        s.aiConversationId = str(row.get("aiConversationId"));
        s.status = str(row.get("status"));
        s.question = str(row.get("question"));
        s.lastMessage = str(row.get("lastMessage"));
        s.messageCount = (int) asLong(row.get("messageCount"));
        s.endedBy = str(row.get("endedBy"));
        s.createdAt = asLong(row.get("createdAt"));
        s.acceptedAt = nullableLong(row.get("acceptedAt"));
        s.closedAt = nullableLong(row.get("closedAt"));
        s.updatedAt = asLong(row.get("updatedAt"));
        return s;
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
}
