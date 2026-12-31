package com.rootbridge.zhixiang.humancustomerservice.repo;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 人工客服会话与消息持久化（MySQL，与 ai_service 同库 ai_customer_service） */
@Repository
public class HumanChatRepository {

    private static final Logger log = LoggerFactory.getLogger(HumanChatRepository.class);
    private static final int MAX_PREVIEW = 500;

    private final JdbcTemplate jdbc;

    public HumanChatRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    public void init() {
        ensureSchema();
    }

    public void ensureSchema() {
        try {
            jdbc.execute("CREATE TABLE IF NOT EXISTS human_chat_session ("
                    + "id VARCHAR(64) NOT NULL,"
                    + "user_id BIGINT NOT NULL,"
                    + "user_name VARCHAR(128) NULL,"
                    + "agent_id BIGINT NULL,"
                    + "agent_name VARCHAR(128) NULL,"
                    + "ai_conversation_id VARCHAR(64) NULL,"
                    + "status VARCHAR(16) NOT NULL,"
                    + "question TEXT NULL,"
                    + "last_message VARCHAR(512) NULL,"
                    + "message_count INT NOT NULL DEFAULT 0,"
                    + "ended_by VARCHAR(16) NULL,"
                    + "created_at BIGINT NOT NULL,"
                    + "accepted_at BIGINT NULL,"
                    + "closed_at BIGINT NULL,"
                    + "updated_at BIGINT NOT NULL,"
                    + "PRIMARY KEY (id),"
                    + "KEY idx_hcs_user (user_id, status),"
                    + "KEY idx_hcs_agent (agent_id, status),"
                    + "KEY idx_hcs_status (status, created_at)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            jdbc.execute("CREATE TABLE IF NOT EXISTS human_chat_message ("
                    + "id BIGINT NOT NULL AUTO_INCREMENT,"
                    + "session_id VARCHAR(64) NOT NULL,"
                    + "sender_role VARCHAR(16) NOT NULL,"
                    + "sender_id BIGINT NULL,"
                    + "sender_name VARCHAR(128) NULL,"
                    + "content TEXT NOT NULL,"
                    + "created_at BIGINT NOT NULL,"
                    + "PRIMARY KEY (id),"
                    + "KEY idx_hcm_session (session_id, id)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            jdbc.execute("CREATE TABLE IF NOT EXISTS human_setting ("
                    + "setting_key VARCHAR(64) NOT NULL,"
                    + "setting_value VARCHAR(255) NOT NULL,"
                    + "updated_at BIGINT NOT NULL,"
                    + "updated_by BIGINT NULL,"
                    + "PRIMARY KEY (setting_key)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            log.info("人工客服表检查/创建完成：human_chat_session / human_chat_message / human_setting");
        } catch (Exception e) {
            log.warn("人工客服会话表初始化失败（服务会继续运行，但会话无法持久化）：{}", e.getMessage());
        }
    }

    // ==================== 系统设置（human_setting 键值表） ====================

    /** 读取整型设置；不存在/解析失败返回 null（由调用方使用配置默认值兜底） */
    public Integer loadIntSetting(String key) {
        try {
            List<String> rows = jdbc.query("SELECT setting_value FROM human_setting WHERE setting_key = ? LIMIT 1",
                    (rs, i) -> rs.getString("setting_value"), key);
            if (rows.isEmpty() || rows.get(0) == null) {
                return null;
            }
            return Integer.valueOf(rows.get(0).trim());
        } catch (Exception e) {
            log.warn("读取人工客服设置失败 key={} err={}", key, e.getMessage());
            return null;
        }
    }

    /** 保存整型设置（存在则覆盖） */
    public void saveIntSetting(String key, int value, Long updatedBy, long now) {
        jdbc.update("INSERT INTO human_setting (setting_key, setting_value, updated_at, updated_by) VALUES (?,?,?,?) "
                        + "ON DUPLICATE KEY UPDATE setting_value = VALUES(setting_value), updated_at = VALUES(updated_at), updated_by = VALUES(updated_by)",
                key, String.valueOf(value), now, updatedBy);
    }

    /** 查询数据库中尚未结束（WAITING/ACTIVE）的人工会话：服务启动时用于恢复到 Redis，不再直接关闭 */
    public List<Map<String, Object>> listOpenSessions() {
        try {
            return jdbc.query("SELECT * FROM human_chat_session WHERE status IN ('WAITING','ACTIVE') ORDER BY created_at ASC",
                    this::mapSession);
        } catch (Exception e) {
            log.warn("查询遗留人工会话失败：{}", e.getMessage());
            return List.of();
        }
    }

    public String displayName(long userId) {
        try {
            List<String> rows = jdbc.query("SELECT nickname, username FROM sys_user WHERE id = ? LIMIT 1",
                    (rs, i) -> {
                        String nickname = rs.getString("nickname");
                        if (nickname != null && !nickname.isBlank()) {
                            return nickname;
                        }
                        return rs.getString("username");
                    }, userId);
            if (!rows.isEmpty() && rows.get(0) != null && !rows.get(0).isBlank()) {
                return rows.get(0);
            }
        } catch (Exception ignore) {
            // 查询失败时回退到默认名称
        }
        return "用户" + userId;
    }

    // ==================== 会话 ====================

    public void saveSession(String id, long userId, String userName, String aiConversationId, String question, long now) {
        jdbc.update("INSERT INTO human_chat_session (id, user_id, user_name, ai_conversation_id, status, question, "
                        + "message_count, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?)",
                id, userId, userName, aiConversationId, "WAITING", clip(question, 2000), 0, now, now);
    }

    public void assignSession(String id, long agentId, String agentName, long acceptedAt) {
        jdbc.update("UPDATE human_chat_session SET status='ACTIVE', agent_id=?, agent_name=?, accepted_at=?, updated_at=? WHERE id=?",
                agentId, agentName, acceptedAt, acceptedAt, id);
    }

    public void requeueSession(String id, long now) {
        jdbc.update("UPDATE human_chat_session SET status='WAITING', agent_id=NULL, agent_name=NULL, accepted_at=NULL, updated_at=? WHERE id=?",
                now, id);
    }

    public void closeSession(String id, String endedBy, long closedAt) {
        jdbc.update("UPDATE human_chat_session SET status='CLOSED', ended_by=?, closed_at=?, updated_at=? WHERE id=?",
                endedBy, closedAt, closedAt, id);
    }

    public Map<String, Object> findSession(String id) {
        try {
            List<Map<String, Object>> rows = jdbc.query("SELECT * FROM human_chat_session WHERE id = ?", this::mapSession, id);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception e) {
            log.warn("查询人工会话失败：{}", e.getMessage());
            return null;
        }
    }

    public Map<String, Object> findLiveByUser(long userId) {
        try {
            List<Map<String, Object>> rows = jdbc.query(
                    "SELECT * FROM human_chat_session WHERE user_id = ? AND status IN ('WAITING','ACTIVE') ORDER BY updated_at DESC LIMIT 1",
                    this::mapSession, userId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    public List<Map<String, Object>> listSessionsByAgent(long agentId, int limit) {
        try {
            return jdbc.query("SELECT * FROM human_chat_session WHERE agent_id = ? "
                            + "ORDER BY CASE status WHEN 'ACTIVE' THEN 0 ELSE 1 END, updated_at DESC LIMIT ?",
                    this::mapSession, agentId, limit);
        } catch (Exception e) {
            log.warn("查询客服会话列表失败：{}", e.getMessage());
            return List.of();
        }
    }

    public int countTodayServed(long agentId, long dayStartMillis) {
        try {
            Integer n = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM human_chat_session WHERE agent_id = ? AND status='CLOSED' AND closed_at >= ?",
                    Integer.class, agentId, dayStartMillis);
            return n == null ? 0 : n;
        } catch (Exception e) {
            return 0;
        }
    }

    // ==================== AI 会话历史（同库 ai_chat_message） ====================

    /**
     * 转人工前的 AI 对话历史（用户与 AI 助手的往来消息），供人工客服在工作台查看上下文。
     * 以 from='ai'（AI 助手回复）/ from='user'（客户提问）返回，并带 aiHistory=true 标记。
     * 查询失败（如 AI 会话表尚未创建）时返回空列表，不影响人工客服主流程。
     */
    public List<Map<String, Object>> listAiHistory(String aiConversationId, long userId, int limit) {
        if (aiConversationId == null || aiConversationId.isBlank()) {
            return List.of();
        }
        int max = Math.max(1, Math.min(limit, 300));
        try {
            List<Map<String, Object>> rows = jdbc.query(
                    "SELECT * FROM (SELECT id, role, content, created_at FROM ai_chat_message "
                            + "WHERE session_id = ? AND user_id = ? AND error = 0 ORDER BY id DESC LIMIT ?) t ORDER BY id ASC",
                    (rs, i) -> {
                        String role = rs.getString("role");
                        boolean assistant = "assistant".equalsIgnoreCase(role);
                        long ts = rs.getLong("created_at");
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("id", "ai-" + rs.getLong("id"));
                        m.put("sessionId", aiConversationId);
                        m.put("from", assistant ? "ai" : "user");
                        m.put("senderId", null);
                        m.put("senderName", assistant ? "AI 助手" : "客户");
                        m.put("content", rs.getString("content"));
                        m.put("createdAt", ts);
                        m.put("time", ts);
                        m.put("aiHistory", true);
                        return m;
                    },
                    aiConversationId, String.valueOf(userId), max);
            return rows == null ? List.of() : rows;
        } catch (Exception e) {
            log.warn("查询 AI 会话历史失败：{}", e.getMessage());
            return List.of();
        }
    }

    // ==================== 消息 ====================

    public Map<String, Object> addMessage(String sessionId, String senderRole, Long senderId, String senderName, String content) {
        long now = System.currentTimeMillis();
        String text = content == null ? "" : content;
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO human_chat_message (session_id, sender_role, sender_id, sender_name, content, created_at) VALUES (?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, sessionId);
            ps.setString(2, senderRole);
            if (senderId == null) {
                ps.setNull(3, java.sql.Types.BIGINT);
            } else {
                ps.setLong(3, senderId);
            }
            ps.setString(4, senderName);
            ps.setString(5, text);
            ps.setLong(6, now);
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey() == null ? 0L : keyHolder.getKey().longValue();
        try {
            jdbc.update("UPDATE human_chat_session SET last_message=?, message_count=message_count+1, updated_at=? WHERE id=?",
                    clip(text, MAX_PREVIEW), now, sessionId);
        } catch (Exception e) {
            log.warn("更新会话预览失败：{}", e.getMessage());
        }
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("id", id);
        msg.put("sessionId", sessionId);
        msg.put("from", senderRole);
        msg.put("senderId", senderId);
        msg.put("senderName", senderName);
        msg.put("content", text);
        msg.put("createdAt", now);
        msg.put("time", now);
        return msg;
    }

    public List<Map<String, Object>> listMessages(String sessionId) {
        try {
            return jdbc.query("SELECT * FROM human_chat_message WHERE session_id = ? ORDER BY id ASC", this::mapMessage, sessionId);
        } catch (Exception e) {
            log.warn("查询人工会话消息失败：{}", e.getMessage());
            return List.of();
        }
    }

    private Map<String, Object> mapSession(ResultSet rs, int rowNum) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getString("id"));
        m.put("userId", rs.getLong("user_id"));
        m.put("userName", rs.getString("user_name"));
        m.put("agentId", rs.getObject("agent_id") == null ? null : rs.getLong("agent_id"));
        m.put("agentName", rs.getString("agent_name"));
        m.put("aiConversationId", rs.getString("ai_conversation_id"));
        m.put("status", rs.getString("status"));
        m.put("question", rs.getString("question"));
        m.put("lastMessage", rs.getString("last_message"));
        m.put("messageCount", rs.getInt("message_count"));
        m.put("endedBy", rs.getString("ended_by"));
        m.put("createdAt", rs.getLong("created_at"));
        m.put("acceptedAt", rs.getObject("accepted_at") == null ? null : rs.getLong("accepted_at"));
        m.put("closedAt", rs.getObject("closed_at") == null ? null : rs.getLong("closed_at"));
        m.put("updatedAt", rs.getLong("updated_at"));
        return m;
    }

    private Map<String, Object> mapMessage(ResultSet rs, int rowNum) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getLong("id"));
        m.put("sessionId", rs.getString("session_id"));
        m.put("from", rs.getString("sender_role"));
        m.put("senderId", rs.getObject("sender_id") == null ? null : rs.getLong("sender_id"));
        m.put("senderName", rs.getString("sender_name"));
        m.put("content", rs.getString("content"));
        m.put("createdAt", rs.getLong("created_at"));
        m.put("time", rs.getLong("created_at"));
        return m;
    }

    private static String clip(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
