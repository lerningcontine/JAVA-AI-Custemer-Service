package com.rootbridge.zhixiang.humancustomerservice.state;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 人工客服实时状态的 Redis 存储（排队、在线客服、进行中会话、接待上限、分布式锁）。
 * <p>
 * Key 设计（统一前缀 {@code human:chat:}）：
 * <ul>
 *   <li>{@code human:chat:queue} — LIST，排队中的 sessionId（FIFO，左出右进）</li>
 *   <li>{@code human:chat:sessions:live} — SET，所有 WAITING/ACTIVE 的 sessionId 索引</li>
 *   <li>{@code human:chat:session:{id}} — STRING(JSON)，进行中会话状态（关闭后删除，历史以 MySQL 为准）</li>
 *   <li>{@code human:chat:user:session:{userId}} — STRING，用户当前会话 id</li>
 *   <li>{@code human:chat:agent:sessions:{agentId}} — SET，客服进行中的 sessionId</li>
 *   <li>{@code human:chat:agent:last_assign} — HASH，客服最近一次被分配时间（用于同负载轮询）</li>
 *   <li>{@code human:chat:online:index} — ZSET，在线客服成员 {@code instanceId:agentId}，score 为过期时间戳</li>
 *   <li>{@code human:chat:online:{instanceId}:{agentId}} — STRING(JSON)，在线客服信息（TTL 与心跳）</li>
 *   <li>{@code human:chat:capacity} — STRING，每名客服最多同时接待客户数</li>
 *   <li>{@code human:chat:lock} — 分布式互斥锁（SET NX PX + Lua 释放）</li>
 * </ul>
 * 所有状态写操作都在分布式锁内执行，保证多实例下的一致性。
 */
@Component
public class HumanStateStore {

    private static final Logger log = LoggerFactory.getLogger(HumanStateStore.class);

    public static final String KEY_PREFIX = "human:chat:";
    public static final String EVENTS_CHANNEL = KEY_PREFIX + "events";

    private static final String LOCK_KEY = KEY_PREFIX + "lock";
    private static final String QUEUE_KEY = KEY_PREFIX + "queue";
    private static final String LIVE_KEY = KEY_PREFIX + "sessions:live";
    private static final String SESSION_KEY_PREFIX = KEY_PREFIX + "session:";
    private static final String USER_SESSION_KEY_PREFIX = KEY_PREFIX + "user:session:";
    private static final String AGENT_SESSIONS_KEY_PREFIX = KEY_PREFIX + "agent:sessions:";
    private static final String LAST_ASSIGN_KEY = KEY_PREFIX + "agent:last_assign";
    private static final String ONLINE_INDEX_KEY = KEY_PREFIX + "online:index";
    private static final String ONLINE_VALUE_KEY_PREFIX = KEY_PREFIX + "online:";
    private static final String CAPACITY_KEY = KEY_PREFIX + "capacity";

    /** 等待获取锁的最长时间：大于锁租约，保证持有者异常崩溃后（锁过期）等待方仍能成功获取 */
    private static final long LOCK_WAIT_MS = 12000L;
    /** 锁租约：操作通常为毫秒级；实例异常退出后最多阻塞其他实例该时长 */
    private static final long LOCK_LEASE_MS = 5000L;

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public HumanStateStore(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    // ==================== 分布式锁 ====================

    public <T> T withLock(Supplier<T> action) {
        String token = UUID.randomUUID().toString();
        long deadline = System.currentTimeMillis() + LOCK_WAIT_MS;
        while (true) {
            Boolean ok;
            try {
                ok = redis.opsForValue().setIfAbsent(LOCK_KEY, token, Duration.ofMillis(LOCK_LEASE_MS));
            } catch (Exception e) {
                throw new IllegalStateException("Redis 不可用，人工客服实时状态无法访问", e);
            }
            if (Boolean.TRUE.equals(ok)) {
                break;
            }
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException("系统繁忙，请稍后重试");
            }
            try {
                Thread.sleep(8L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("操作被中断，请重试");
            }
        }
        try {
            return action.get();
        } finally {
            try {
                redis.execute(UNLOCK_SCRIPT, Collections.singletonList(LOCK_KEY), token);
            } catch (Exception e) {
                log.warn("释放人工客服分布式锁失败：{}", e.getMessage());
            }
        }
    }

    public void runLocked(Runnable action) {
        withLock(() -> {
            action.run();
            return null;
        });
    }

    // ==================== 会话 ====================

    public void saveSession(HumanSession s) {
        try {
            redis.opsForValue().set(SESSION_KEY_PREFIX + s.id, mapper.writeValueAsString(s));
        } catch (Exception e) {
            throw new IllegalStateException("保存会话状态失败：" + e.getMessage(), e);
        }
    }

    public HumanSession findSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        try {
            String raw = redis.opsForValue().get(SESSION_KEY_PREFIX + sessionId);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return mapper.readValue(raw, HumanSession.class);
        } catch (Exception e) {
            log.warn("读取会话状态失败 sessionId={} err={}", sessionId, e.getMessage());
            return null;
        }
    }

    public void removeSession(String sessionId) {
        if (sessionId != null) {
            redis.delete(SESSION_KEY_PREFIX + sessionId);
        }
    }

    public void addLive(String sessionId) {
        redis.opsForSet().add(LIVE_KEY, sessionId);
    }

    public void removeLive(String sessionId) {
        redis.opsForSet().remove(LIVE_KEY, sessionId);
    }

    public Set<String> liveSessionIds() {
        Set<String> members = redis.opsForSet().members(LIVE_KEY);
        return members == null ? new LinkedHashSet<>() : new LinkedHashSet<>(members);
    }

    // ==================== 用户当前会话 ====================

    public void setUserSession(long userId, String sessionId) {
        redis.opsForValue().set(USER_SESSION_KEY_PREFIX + userId, sessionId);
    }

    public String getUserSessionId(long userId) {
        return redis.opsForValue().get(USER_SESSION_KEY_PREFIX + userId);
    }

    public void clearUserSession(long userId, String sessionId) {
        String key = USER_SESSION_KEY_PREFIX + userId;
        try {
            String cur = redis.opsForValue().get(key);
            if (cur == null || sessionId == null || sessionId.equals(cur)) {
                redis.delete(key);
            }
        } catch (Exception e) {
            log.warn("清理用户当前会话失败 userId={} err={}", userId, e.getMessage());
        }
    }

    // ==================== 用户在线辅助标记（用于跨实例判断用户是否已重连） ====================

    private static final String USER_PRESENT_KEY_PREFIX = KEY_PREFIX + "user:present:";

    /** 标记用户当前有活跃连接（TTL 为离线宽限时间；用户重连到其他实例后，原实例的离线关闭定时器据此放弃关闭） */
    public void markUserPresent(long userId, long ttlSeconds) {
        try {
            redis.opsForValue().set(USER_PRESENT_KEY_PREFIX + userId, "1", Duration.ofSeconds(Math.max(1L, ttlSeconds)));
        } catch (Exception e) {
            log.warn("标记用户在线失败 userId={} err={}", userId, e.getMessage());
        }
    }

    public boolean isUserPresent(long userId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(USER_PRESENT_KEY_PREFIX + userId));
        } catch (Exception e) {
            return false;
        }
    }

    // ==================== 客服会话集合 ====================

    public void addAgentSession(long agentId, String sessionId) {
        redis.opsForSet().add(AGENT_SESSIONS_KEY_PREFIX + agentId, sessionId);
    }

    public void removeAgentSession(Long agentId, String sessionId) {
        if (agentId == null || sessionId == null) {
            return;
        }
        redis.opsForSet().remove(AGENT_SESSIONS_KEY_PREFIX + agentId, sessionId);
    }

    public Set<String> agentSessionIds(long agentId) {
        Set<String> members = redis.opsForSet().members(AGENT_SESSIONS_KEY_PREFIX + agentId);
        return members == null ? new LinkedHashSet<>() : new LinkedHashSet<>(members);
    }

    // ==================== 排队队列（FIFO） ====================

    /** 入队（先去重再追加到队尾） */
    public void enqueueWaiting(String sessionId) {
        redis.opsForList().remove(QUEUE_KEY, 0, sessionId);
        redis.opsForList().rightPush(QUEUE_KEY, sessionId);
    }

    public void removeFromQueue(String sessionId) {
        redis.opsForList().remove(QUEUE_KEY, 0, sessionId);
    }

    public String queueHead() {
        return redis.opsForList().index(QUEUE_KEY, 0);
    }

    public List<String> queueIds() {
        List<String> ids = redis.opsForList().range(QUEUE_KEY, 0, -1);
        return ids == null ? new ArrayList<>() : ids;
    }

    public int queueSize() {
        Long n = redis.opsForList().size(QUEUE_KEY);
        return n == null ? 0 : n.intValue();
    }

    /** 队列位次（从 1 开始；不在队列中返回 1） */
    public int queuePosition(String sessionId) {
        List<String> ids = queueIds();
        int i = ids.indexOf(sessionId);
        return i >= 0 ? i + 1 : 1;
    }

    /** 用整理后的顺序整体重写队列（调用方需持有分布式锁） */
    public void rewriteQueue(List<String> sessionIds) {
        redis.delete(QUEUE_KEY);
        if (sessionIds != null && !sessionIds.isEmpty()) {
            redis.opsForList().rightPushAll(QUEUE_KEY, sessionIds.toArray(new String[0]));
        }
    }

    // ==================== 在线客服（带心跳 TTL） ====================

    /** 在线客服视图对象 */
    public record OnlineAgent(long agentId, String name, String instanceId) {
    }

    /**
     * 标记/刷新某个实例上的客服在线：写在线信息（TTL）并把成员过期时间写入 ZSET。
     * 以 {@code instanceId:agentId} 为成员，支持同一账号多实例/多标签页同时在线。
     */
    public void setAgentOnline(String instanceId, long agentId, String name, long ttlMs) {
        String member = onlineMember(instanceId, agentId);
        long until = System.currentTimeMillis() + ttlMs;
        Map<String, Object> val = new LinkedHashMap<>();
        val.put("agentId", agentId);
        val.put("name", name == null ? "" : name);
        val.put("instanceId", instanceId);
        String key = ONLINE_VALUE_KEY_PREFIX + member;
        try {
            redis.opsForValue().set(key, mapper.writeValueAsString(val), Duration.ofMillis(ttlMs));
            redis.opsForZSet().add(ONLINE_INDEX_KEY, member, until);
        } catch (Exception e) {
            throw new IllegalStateException("写入客服在线状态失败：" + e.getMessage(), e);
        }
        pruneExpiredOnline(System.currentTimeMillis());
    }

    /** 移除某个实例上的客服在线状态（不影响该账号在其他实例的在线状态） */
    public void removeAgentOnline(String instanceId, long agentId) {
        String member = onlineMember(instanceId, agentId);
        try {
            redis.opsForZSet().remove(ONLINE_INDEX_KEY, member);
            redis.delete(ONLINE_VALUE_KEY_PREFIX + member);
        } catch (Exception e) {
            log.warn("移除客服在线状态失败 agentId={} err={}", agentId, e.getMessage());
        }
    }

    private static String onlineMember(String instanceId, long agentId) {
        return instanceId + ":" + agentId;
    }

    /** 清理过期的在线成员（ZSET 分数为过期时间） */
    public void pruneExpiredOnline(long now) {
        try {
            Set<String> expired = redis.opsForZSet().rangeByScore(ONLINE_INDEX_KEY, 0, now);
            if (expired == null || expired.isEmpty()) {
                return;
            }
            for (String member : expired) {
                redis.delete(ONLINE_VALUE_KEY_PREFIX + member);
            }
            redis.opsForZSet().remove(ONLINE_INDEX_KEY, expired.toArray());
        } catch (Exception e) {
            log.warn("清理过期在线客服失败：{}", e.getMessage());
        }
    }

    /**
     * 当前有效在线客服（按 agentId 去重，自动清理过期项）。
     * 调用方需持有分布式锁（会清理过期 key）。
     */
    public List<OnlineAgent> onlineAgents(long now) {
        pruneExpiredOnline(now);
        Set<String> members = redis.opsForZSet().rangeByScore(ONLINE_INDEX_KEY, now + 1, Double.POSITIVE_INFINITY);
        if (members == null || members.isEmpty()) {
            return new ArrayList<>();
        }
        Map<Long, OnlineAgent> byAgent = new LinkedHashMap<>();
        for (String member : members) {
            String raw = redis.opsForValue().get(ONLINE_VALUE_KEY_PREFIX + member);
            if (raw == null || raw.isBlank()) {
                redis.opsForZSet().remove(ONLINE_INDEX_KEY, member);
                continue;
            }
            try {
                JsonNode node = mapper.readTree(raw);
                long agentId = node.path("agentId").asLong(0);
                if (agentId <= 0) {
                    continue;
                }
                String name = node.path("name").asText("");
                String instanceId = node.path("instanceId").asText("");
                byAgent.putIfAbsent(agentId, new OnlineAgent(agentId, name, instanceId));
            } catch (Exception e) {
                log.warn("解析在线客服信息失败 member={} err={}", member, e.getMessage());
            }
        }
        return new ArrayList<>(byAgent.values());
    }

    /** 客服是否在线（任意实例） */
    public boolean isAgentOnline(long agentId, long now) {
        for (OnlineAgent a : onlineAgents(now)) {
            if (a.agentId() == agentId) {
                return true;
            }
        }
        return false;
    }

    // ==================== 客服最近分配时间（同负载轮询） ====================

    public long getLastAssign(long agentId) {
        try {
            Object v = redis.opsForHash().get(LAST_ASSIGN_KEY, String.valueOf(agentId));
            return v == null ? 0L : Long.parseLong(String.valueOf(v));
        } catch (Exception e) {
            return 0L;
        }
    }

    public void setLastAssign(long agentId, long ts) {
        try {
            redis.opsForHash().put(LAST_ASSIGN_KEY, String.valueOf(agentId), String.valueOf(ts));
        } catch (Exception e) {
            log.warn("记录最近分配时间失败 agentId={} err={}", agentId, e.getMessage());
        }
    }

    // ==================== 接待上限 ====================

    public Integer getCapacity() {
        try {
            String v = redis.opsForValue().get(CAPACITY_KEY);
            if (v == null || v.isBlank()) {
                return null;
            }
            return Integer.valueOf(v.trim());
        } catch (Exception e) {
            log.warn("读取接待上限失败：{}", e.getMessage());
            return null;
        }
    }

    public void setCapacity(int value) {
        try {
            redis.opsForValue().set(CAPACITY_KEY, String.valueOf(value));
        } catch (Exception e) {
            log.warn("写入接待上限失败：{}", e.getMessage());
        }
    }
}
