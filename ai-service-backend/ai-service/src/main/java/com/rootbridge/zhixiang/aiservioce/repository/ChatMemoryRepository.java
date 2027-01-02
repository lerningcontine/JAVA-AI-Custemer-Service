package com.rootbridge.zhixiang.aiservioce.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.aiservioce.config.ChatMemoryProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * AI 智能客服会话记忆存储：
 * <ul>
 *   <li>MySQL 为主存储：{@code ai_chat_session}（会话）+ {@code ai_chat_message}（消息，含引用元信息 JSON）</li>
 *   <li>Redis 为缓存：会话最近历史（供拼装模型上下文）与用户会话列表（TTL 默认 24h，列表 5 分钟）</li>
 *   <li>降级：MySQL 或 Redis 不可用时自动熔断 30s 并降级（问答仍可用，历史退回前端携带的 history）</li>
 * </ul>
 * conversationId 由服务端生成（cs + 32 位 hex），所有读写都带 userId 归属校验。
 */
@Repository
public class ChatMemoryRepository {

    private static final Logger log = LoggerFactory.getLogger(ChatMemoryRepository.class);

    private static final String HISTORY_KEY_PREFIX = "zhixiang:chat:history:";
    private static final String SESSIONS_KEY_PREFIX = "zhixiang:chat:sessions:";
    private static final long SESSION_LIST_CACHE_SECONDS = 300L;
    private static final long FAILURE_BACKOFF_MS = 30_000L;
    /** Redis 中每个会话缓存的历史消息条数上限（读取时再按调用方 maxMessages 截取最近若干条） */
    private static final int HISTORY_CACHE_MAX = 40;
    private static final int TITLE_MAX_CHARS = 18;
    private static final int CONVERSATION_ID_MAX_LEN = 40;
    private static final String DEFAULT_TITLE = "新对话";

    private static final String DDL_SESSION = """
            CREATE TABLE IF NOT EXISTS ai_chat_session (
              id VARCHAR(40) NOT NULL COMMENT '会话ID（conversationId）',
              user_id VARCHAR(40) NOT NULL COMMENT '归属用户ID',
              title VARCHAR(200) NOT NULL DEFAULT '新对话' COMMENT '会话标题',
              message_count INT NOT NULL DEFAULT 0 COMMENT '消息条数',
              created_at BIGINT NOT NULL COMMENT '创建时间(ms)',
              updated_at BIGINT NOT NULL COMMENT '最近更新时间(ms)',
              PRIMARY KEY (id),
              KEY idx_chat_session_user (user_id, updated_at)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI智能客服会话'
            """;

    private static final String DDL_MESSAGE = """
            CREATE TABLE IF NOT EXISTS ai_chat_message (
              id BIGINT NOT NULL AUTO_INCREMENT COMMENT '消息自增ID',
              session_id VARCHAR(40) NOT NULL COMMENT '所属会话ID',
              user_id VARCHAR(40) NOT NULL COMMENT '归属用户ID',
              role VARCHAR(16) NOT NULL COMMENT 'user / assistant',
              content MEDIUMTEXT COMMENT '消息内容',
              error TINYINT NOT NULL DEFAULT 0 COMMENT '是否失败消息',
              model VARCHAR(64) DEFAULT NULL COMMENT '回答模型',
              clearance VARCHAR(8) DEFAULT NULL COMMENT '回答时的可访问密级',
              latency_ms INT DEFAULT NULL COMMENT '回答耗时(ms)',
              references_json MEDIUMTEXT COMMENT '参考知识元信息(JSON数组，不含全文)',
              created_at BIGINT NOT NULL COMMENT '创建时间(ms)',
              PRIMARY KEY (id),
              KEY idx_chat_message_session (session_id, id),
              KEY idx_chat_message_user (user_id, created_at)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI智能客服消息'
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate txTemplate;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final ChatMemoryProperties props;

    private volatile boolean schemaReady = false;
    private volatile long dbUnavailableUntil = 0L;
    private volatile long redisUnavailableUntil = 0L;

    public ChatMemoryRepository(JdbcTemplate jdbc, TransactionTemplate txTemplate, StringRedisTemplate redis,
                           ObjectMapper objectMapper, ChatMemoryProperties props) {
        this.jdbc = jdbc;
        this.txTemplate = txTemplate;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.props = props;
    }

    /** 保存一轮问答的结果：conversationId 为最终落库的会话 ID（会话属于他人或缺失时会新建） */
    public record SavedTurn(String conversationId, String title, boolean persisted) {}

    // ==================== 读 ====================

    /** 会话是否属于该用户（不存在 / 属于他人 / 存储不可用均返回 false） */
    public boolean owns(String conversationId, String userId) {
        if (!usable(conversationId) || blank(userId) || !dbAvailable()) {
            return false;
        }
        try {
            ensureSchema();
            List<String> owners = jdbc.query("SELECT user_id FROM ai_chat_session WHERE id = ?",
                    (rs, i) -> rs.getString(1), conversationId.trim());
            dbOk();
            return !owners.isEmpty() && userId.equals(owners.get(0));
        } catch (RuntimeException e) {
            markDbFailure(e);
            return false;
        }
    }

    /**
     * 取会话最近的历史消息（升序），用于拼装模型上下文。
     * 只返回属于该用户的会话；优先 Redis，未命中查 MySQL 并回填缓存。
     */
    public List<Map<String, Object>> loadHistory(String conversationId, String userId, int maxMessages) {
        List<Map<String, Object>> empty = new ArrayList<>();
        if (!usable(conversationId) || blank(userId) || maxMessages <= 0 || !props.isEnabled()) {
            return empty;
        }
        String id = conversationId.trim();
        if (!owns(id, userId)) {
            return empty;
        }
        String cacheKey = HISTORY_KEY_PREFIX + id;
        String cached = redisGet(cacheKey);
        if (cached != null) {
            try {
                List<Map<String, Object>> list = objectMapper.readValue(cached, new TypeReference<>() {});
                return tail(list, maxMessages);
            } catch (Exception ignore) {
                // 缓存内容异常时回源数据库
            }
        }
        if (!dbAvailable()) {
            return empty;
        }
        try {
            ensureSchema();
            int fetch = Math.max(maxMessages, HISTORY_CACHE_MAX);
            List<Map<String, Object>> rows = jdbc.query(
                    "SELECT role, content FROM ai_chat_message WHERE session_id = ? AND error = 0 "
                            + "AND content IS NOT NULL AND content <> '' ORDER BY id DESC LIMIT ?",
                    (rs, i) -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("role", rs.getString("role"));
                        m.put("content", rs.getString("content"));
                        return m;
                    },
                    id, fetch);
            dbOk();
            Collections.reverse(rows);
            redisSet(cacheKey, toJson(rows), props.getCacheTtlSeconds());
            return tail(rows, maxMessages);
        } catch (RuntimeException e) {
            markDbFailure(e);
            return empty;
        }
    }

    /** 当前用户的会话列表（有消息的会话，按最近更新倒序） */
    public List<Map<String, Object>> listSessions(String userId) {
        if (blank(userId) || !props.isEnabled() || !dbAvailable()) {
            return new ArrayList<>();
        }
        String cacheKey = SESSIONS_KEY_PREFIX + userId;
        String cached = redisGet(cacheKey);
        if (cached != null) {
            try {
                return objectMapper.readValue(cached, new TypeReference<>() {});
            } catch (Exception ignore) {
                // 回源数据库
            }
        }
        try {
            ensureSchema();
            List<Map<String, Object>> list = jdbc.query(
                    "SELECT id, title, message_count, created_at, updated_at FROM ai_chat_session "
                            + "WHERE user_id = ? AND message_count > 0 ORDER BY updated_at DESC LIMIT ?",
                    (rs, i) -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("id", rs.getString("id"));
                        m.put("title", rs.getString("title"));
                        m.put("messageCount", rs.getInt("message_count"));
                        m.put("createdAt", rs.getLong("created_at"));
                        m.put("updatedAt", rs.getLong("updated_at"));
                        return m;
                    },
                    userId, Math.max(1, props.getSessionListLimit()));
            dbOk();
            redisSet(cacheKey, toJson(list), Math.min(props.getCacheTtlSeconds(), SESSION_LIST_CACHE_SECONDS));
            return list;
        } catch (RuntimeException e) {
            markDbFailure(e);
            return new ArrayList<>();
        }
    }

    /** 会话详情（含最近消息与引用元信息）；会话不存在或不属于该用户返回 null */
    public Map<String, Object> getSession(String conversationId, String userId) {
        if (!usable(conversationId) || blank(userId) || !props.isEnabled() || !dbAvailable()) {
            return null;
        }
        String id = conversationId.trim();
        try {
            ensureSchema();
            List<Map<String, Object>> sessions = jdbc.query(
                    "SELECT id, title, message_count, created_at, updated_at FROM ai_chat_session "
                            + "WHERE id = ? AND user_id = ?",
                    (rs, i) -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("id", rs.getString("id"));
                        m.put("title", rs.getString("title"));
                        m.put("messageCount", rs.getInt("message_count"));
                        m.put("createdAt", rs.getLong("created_at"));
                        m.put("updatedAt", rs.getLong("updated_at"));
                        return m;
                    },
                    id, userId);
            if (sessions.isEmpty()) {
                dbOk();
                return null;
            }
            Map<String, Object> session = sessions.get(0);
            int limit = Math.max(1, props.getSessionMessagesLimit());
            List<Map<String, Object>> messages = jdbc.query(
                    "SELECT id, role, content, error, model, clearance, latency_ms, references_json, created_at "
                            + "FROM ai_chat_message WHERE session_id = ? ORDER BY id DESC LIMIT ?",
                    (rs, i) -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("id", rs.getLong("id"));
                        m.put("role", rs.getString("role"));
                        m.put("content", rs.getString("content"));
                        m.put("error", rs.getInt("error") != 0);
                        m.put("model", rs.getString("model"));
                        m.put("clearance", rs.getString("clearance"));
                        m.put("latencyMs", rs.getObject("latency_ms") == null ? null : rs.getInt("latency_ms"));
                        m.put("references", parseReferences(rs.getString("references_json")));
                        m.put("createdAt", rs.getLong("created_at"));
                        return m;
                    },
                    id, limit);
            dbOk();
            Collections.reverse(messages);
            session.put("messages", messages);
            return session;
        } catch (RuntimeException e) {
            markDbFailure(e);
            return null;
        }
    }

    // ==================== 写 ====================

    /** 新建空会话（conversationId 由服务端生成），返回会话摘要 */
    public Map<String, Object> createSession(String userId, String title) {
        if (blank(userId) || !props.isEnabled()) {
            throw new IllegalStateException("会话持久化未启用");
        }
        if (!dbAvailable()) {
            throw new IllegalStateException("会话存储暂不可用，请稍后再试");
        }
        long now = System.currentTimeMillis();
        String id = newConversationId();
        String t = normalizeTitle(title, DEFAULT_TITLE);
        try {
            ensureSchema();
            jdbc.update("INSERT INTO ai_chat_session (id, user_id, title, message_count, created_at, updated_at) "
                    + "VALUES (?, ?, ?, 0, ?, ?)", id, userId, t, now, now);
            dbOk();
            evictSessions(userId);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("title", t);
            m.put("messageCount", 0);
            m.put("createdAt", now);
            m.put("updatedAt", now);
            return m;
        } catch (RuntimeException e) {
            markDbFailure(e);
            throw new IllegalStateException("会话存储暂不可用，请稍后再试");
        }
    }

    /**
     * 保存一轮问答：会话（不存在则创建 / 属于他人则新建，绝不复用他人会话）+ 用户消息 + 助手消息。
     * 数据库异常时降级返回 persisted=false（不抛出，不阻断问答）。
     */
    public SavedTurn saveTurn(String conversationId, String userId, String question, String reply,
                              String model, String clearance, Integer latencyMs,
                              List<Map<String, Object>> references) {
        String incoming = usable(conversationId) ? conversationId.trim() : null;
        if (blank(userId) || blank(question) || reply == null || !props.isEnabled() || !dbAvailable()) {
            return new SavedTurn(incoming, null, false);
        }
        long now = System.currentTimeMillis();
        String defaultTitle = titleFrom(question);
        String refsJson = toJson(stripReferenceContent(references));
        SavedTurn saved;
        try {
            saved = txTemplate.execute(status -> {
                ensureSchema();
                String sessionId;
                String title;
                List<Map<String, Object>> rows = incoming == null ? List.of()
                        : jdbc.queryForList("SELECT user_id, title FROM ai_chat_session WHERE id = ?", incoming);
                if (rows.isEmpty()) {
                    // 会话不存在（或未带 conversationId）：使用传入的合法 ID，否则生成新 ID
                    sessionId = incoming != null ? incoming : newConversationId();
                    title = defaultTitle;
                    jdbc.update("INSERT INTO ai_chat_session (id, user_id, title, message_count, created_at, updated_at) "
                            + "VALUES (?, ?, ?, 0, ?, ?)", sessionId, userId, title, now, now);
                } else if (!userId.equals(String.valueOf(rows.get(0).get("user_id")))) {
                    // 传入的会话属于其他用户：另建新会话，避免越权写入/覆盖
                    sessionId = newConversationId();
                    title = defaultTitle;
                    jdbc.update("INSERT INTO ai_chat_session (id, user_id, title, message_count, created_at, updated_at) "
                            + "VALUES (?, ?, ?, 0, ?, ?)", sessionId, userId, title, now, now);
                } else {
                    sessionId = incoming;
                    title = rows.get(0).get("title") == null ? "" : String.valueOf(rows.get(0).get("title"));
                    if (title.isBlank() || DEFAULT_TITLE.equals(title)) {
                        title = defaultTitle;
                        jdbc.update("UPDATE ai_chat_session SET title = ? WHERE id = ?", title, sessionId);
                    }
                }
                jdbc.update("INSERT INTO ai_chat_message (session_id, user_id, role, content, error, created_at) "
                        + "VALUES (?, ?, 'user', ?, 0, ?)", sessionId, userId, question, now);
                jdbc.update("INSERT INTO ai_chat_message (session_id, user_id, role, content, error, model, clearance, "
                                + "latency_ms, references_json, created_at) VALUES (?, ?, 'assistant', ?, 0, ?, ?, ?, ?, ?)",
                        sessionId, userId, reply, model, clearance, latencyMs, refsJson, now + 1);
                jdbc.update("UPDATE ai_chat_session SET message_count = message_count + 2, updated_at = ? WHERE id = ?",
                        now, sessionId);
                trimMessages(sessionId);
                return new SavedTurn(sessionId, title, true);
            });
            dbOk();
        } catch (RuntimeException e) {
            markDbFailure(e);
            return new SavedTurn(incoming, null, false);
        }
        if (saved != null && saved.persisted()) {
            // 保存后刷新该会话的历史缓存（不删缓存，避免每轮问答都 miss）；会话列表缓存直接失效
            refreshHistoryCache(saved.conversationId());
            if (incoming != null && !incoming.equals(saved.conversationId())) {
                evictHistory(incoming);
            }
            evictSessions(userId);
        }
        return saved == null ? new SavedTurn(incoming, null, false) : saved;
    }

    /** 会话新增一轮后，把最近 HISTORY_CACHE_MAX 条消息回填到 Redis 历史缓存 */
    private void refreshHistoryCache(String sessionId) {
        if (blank(sessionId) || !props.isEnabled() || !props.isRedisEnabled()
                || System.currentTimeMillis() < redisUnavailableUntil) {
            return;
        }
        try {
            ensureSchema();
            List<Map<String, Object>> rows = jdbc.query(
                    "SELECT role, content FROM ai_chat_message WHERE session_id = ? AND error = 0 "
                            + "AND content IS NOT NULL AND content <> '' ORDER BY id DESC LIMIT ?",
                    (rs, i) -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("role", rs.getString("role"));
                        m.put("content", rs.getString("content"));
                        return m;
                    },
                    sessionId, HISTORY_CACHE_MAX);
            dbOk();
            Collections.reverse(rows);
            redisSet(HISTORY_KEY_PREFIX + sessionId, toJson(rows), props.getCacheTtlSeconds());
        } catch (RuntimeException e) {
            log.debug("回填会话历史缓存失败（忽略）: {}", rootMessage(e));
        }
    }

    /** 重命名会话（1~100 字） */
    public boolean renameSession(String conversationId, String userId, String title) {
        if (!usable(conversationId) || blank(userId) || blank(title)) {
            return false;
        }
        String t = title.trim();
        if (t.length() > 100) {
            t = t.substring(0, 100);
        }
        if (!props.isEnabled()) {
            return false;
        }
        if (!dbAvailable()) {
            throw new IllegalStateException("会话存储暂不可用，请稍后再试");
        }
        try {
            ensureSchema();
            int n = jdbc.update("UPDATE ai_chat_session SET title = ?, updated_at = ? WHERE id = ? AND user_id = ?",
                    t, System.currentTimeMillis(), conversationId.trim(), userId);
            dbOk();
            if (n > 0) {
                evictSessions(userId);
            }
            return n > 0;
        } catch (RuntimeException e) {
            markDbFailure(e);
            throw new IllegalStateException("会话存储暂不可用，请稍后再试");
        }
    }

    /** 删除会话及其消息 */
    public boolean deleteSession(String conversationId, String userId) {
        if (!usable(conversationId) || blank(userId) || !props.isEnabled()) {
            return false;
        }
        if (!dbAvailable()) {
            throw new IllegalStateException("会话存储暂不可用，请稍后再试");
        }
        String id = conversationId.trim();
        try {
            Boolean removed = txTemplate.execute(status -> {
                ensureSchema();
                Integer owned = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai_chat_session WHERE id = ? AND user_id = ?", Integer.class, id, userId);
                if (owned == null || owned == 0) {
                    return false;
                }
                jdbc.update("DELETE FROM ai_chat_message WHERE session_id = ? AND user_id = ?", id, userId);
                jdbc.update("DELETE FROM ai_chat_session WHERE id = ? AND user_id = ?", id, userId);
                return true;
            });
            dbOk();
            if (Boolean.TRUE.equals(removed)) {
                evictHistory(id);
                evictSessions(userId);
                return true;
            }
            return false;
        } catch (RuntimeException e) {
            markDbFailure(e);
            throw new IllegalStateException("会话存储暂不可用，请稍后再试");
        }
    }

    /** 清空会话消息（保留会话与标题） */
    public boolean clearSession(String conversationId, String userId) {
        if (!usable(conversationId) || blank(userId) || !props.isEnabled()) {
            return false;
        }
        if (!dbAvailable()) {
            throw new IllegalStateException("会话存储暂不可用，请稍后再试");
        }
        String id = conversationId.trim();
        try {
            Boolean cleared = txTemplate.execute(status -> {
                ensureSchema();
                Integer owned = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai_chat_session WHERE id = ? AND user_id = ?", Integer.class, id, userId);
                if (owned == null || owned == 0) {
                    return false;
                }
                jdbc.update("DELETE FROM ai_chat_message WHERE session_id = ? AND user_id = ?", id, userId);
                jdbc.update("UPDATE ai_chat_session SET message_count = 0, updated_at = ? WHERE id = ?",
                        System.currentTimeMillis(), id);
                return true;
            });
            dbOk();
            if (Boolean.TRUE.equals(cleared)) {
                evictHistory(id);
                evictSessions(userId);
                return true;
            }
            return false;
        } catch (RuntimeException e) {
            markDbFailure(e);
            throw new IllegalStateException("会话存储暂不可用，请稍后再试");
        }
    }

    // ==================== 状态 / 工具 ====================

    /** 存储健康状态（/api/chat/info 展示） */
    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", props.isEnabled());
        m.put("storage", "mysql");
        m.put("cache", props.isRedisEnabled() ? "redis" : "off");
        m.put("tables", List.of("ai_chat_session", "ai_chat_message"));
        m.put("dbReady", props.isEnabled() && probeDb());
        m.put("redisReady", props.isEnabled() && props.isRedisEnabled() && probeRedis());
        return m;
    }

    public String newConversationId() {
        return "cs" + UUID.randomUUID().toString().replace("-", "");
    }

    private boolean probeDb() {
        if (System.currentTimeMillis() < dbUnavailableUntil) {
            return false;
        }
        try {
            ensureSchema();
            jdbc.queryForObject("SELECT 1", Integer.class);
            dbOk();
            return true;
        } catch (RuntimeException e) {
            markDbFailure(e);
            return false;
        }
    }

    private boolean probeRedis() {
        if (!props.isRedisEnabled() || System.currentTimeMillis() < redisUnavailableUntil) {
            return false;
        }
        try {
            String pong = redis.execute((RedisCallback<String>) conn -> conn.ping());
            redisOk();
            return pong != null;
        } catch (RuntimeException e) {
            markRedisFailure(e);
            return false;
        }
    }

    /** 每会话最多保留 maxMessagesPerSession 条，超出时裁剪最旧消息 */
    private void trimMessages(String sessionId) {
        int keep = Math.max(2, props.getMaxMessagesPerSession());
        try {
            jdbc.update("DELETE FROM ai_chat_message WHERE session_id = ? AND id < ("
                            + "SELECT keep_from FROM (SELECT id AS keep_from FROM ai_chat_message "
                            + "WHERE session_id = ? ORDER BY id DESC LIMIT 1 OFFSET ?) x)",
                    sessionId, sessionId, keep - 1);
        } catch (RuntimeException e) {
            log.debug("裁剪会话历史消息失败（忽略）: {}", rootMessage(e));
        }
    }

    private void ensureSchema() {
        if (schemaReady) {
            return;
        }
        synchronized (this) {
            if (schemaReady) {
                return;
            }
            jdbc.execute(DDL_SESSION);
            jdbc.execute(DDL_MESSAGE);
            schemaReady = true;
            log.info("会话记忆表已就绪：ai_chat_session / ai_chat_message");
        }
    }

    private boolean dbAvailable() {
        return props.isEnabled() && System.currentTimeMillis() >= dbUnavailableUntil;
    }

    private void dbOk() {
        dbUnavailableUntil = 0L;
    }

    private void markDbFailure(RuntimeException e) {
        dbUnavailableUntil = System.currentTimeMillis() + FAILURE_BACKOFF_MS;
        log.warn("会话记忆数据库不可用，{} 秒内跳过持久化（问答继续，记忆退回请求 history）: {}",
                FAILURE_BACKOFF_MS / 1000, rootMessage(e));
    }

    private void redisOk() {
        redisUnavailableUntil = 0L;
    }

    private void markRedisFailure(RuntimeException e) {
        redisUnavailableUntil = System.currentTimeMillis() + FAILURE_BACKOFF_MS;
        log.warn("会话缓存 Redis 不可用，{} 秒内跳过缓存（读写直接走 MySQL）: {}",
                FAILURE_BACKOFF_MS / 1000, rootMessage(e));
    }

    private String redisGet(String key) {
        if (!props.isEnabled() || !props.isRedisEnabled()
                || System.currentTimeMillis() < redisUnavailableUntil) {
            return null;
        }
        try {
            String v = redis.opsForValue().get(key);
            redisOk();
            return v;
        } catch (RuntimeException e) {
            markRedisFailure(e);
            return null;
        }
    }

    private void redisSet(String key, String value, long ttlSeconds) {
        if (value == null || !props.isEnabled() || !props.isRedisEnabled()
                || System.currentTimeMillis() < redisUnavailableUntil) {
            return;
        }
        try {
            redis.opsForValue().set(key, value, Duration.ofSeconds(Math.max(1L, ttlSeconds)));
            redisOk();
        } catch (RuntimeException e) {
            markRedisFailure(e);
        }
    }

    private void evictHistory(String conversationId) {
        if (!blank(conversationId)) {
            redisDel(HISTORY_KEY_PREFIX + conversationId.trim());
        }
    }

    private void evictSessions(String userId) {
        if (!blank(userId)) {
            redisDel(SESSIONS_KEY_PREFIX + userId);
        }
    }

    private void redisDel(String key) {
        if (!props.isEnabled() || !props.isRedisEnabled()
                || System.currentTimeMillis() < redisUnavailableUntil) {
            return;
        }
        try {
            redis.delete(key);
            redisOk();
        } catch (RuntimeException e) {
            markRedisFailure(e);
        }
    }

    /** 引用元信息落库时剥离全文 content（全文点击引用时由 /api/chat/reference 按 chunkId 拉取） */
    private static List<Map<String, Object>> stripReferenceContent(List<Map<String, Object>> references) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (references == null) {
            return out;
        }
        for (Map<String, Object> ref : references) {
            if (ref == null) {
                continue;
            }
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Object> en : ref.entrySet()) {
                if (!"content".equals(en.getKey())) {
                    copy.put(en.getKey(), en.getValue());
                }
            }
            out.add(copy);
        }
        return out;
    }

    private List<Map<String, Object>> parseReferences(String json) {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return null;
        }
    }

    private static List<Map<String, Object>> tail(List<Map<String, Object>> list, int max) {
        if (list == null) {
            return new ArrayList<>();
        }
        if (list.size() <= max) {
            return new ArrayList<>(list);
        }
        return new ArrayList<>(list.subList(list.size() - max, list.size()));
    }

    private static String titleFrom(String question) {
        String q = question == null ? "" : question.replaceAll("\\s+", " ").trim();
        if (q.isEmpty()) {
            return DEFAULT_TITLE;
        }
        return normalizeTitle(q.length() > TITLE_MAX_CHARS ? q.substring(0, TITLE_MAX_CHARS) + "…" : q, DEFAULT_TITLE);
    }

    private static String normalizeTitle(String title, String fallback) {
        String t = title == null ? "" : title.replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) {
            t = fallback;
        }
        if (t.length() > 100) {
            t = t.substring(0, 100);
        }
        return t;
    }

    /** 合法 conversationId：非空、长度 ≤ 40、只含字母数字/下划线/连字符，且不以 tmp 开头（前端占位 ID） */
    private static boolean usable(String conversationId) {
        if (conversationId == null) {
            return false;
        }
        String id = conversationId.trim();
        if (id.isEmpty() || id.length() > CONVERSATION_ID_MAX_LEN) {
            return false;
        }
        if (id.startsWith("tmp") || id.startsWith("local")) {
            return false;
        }
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
}
