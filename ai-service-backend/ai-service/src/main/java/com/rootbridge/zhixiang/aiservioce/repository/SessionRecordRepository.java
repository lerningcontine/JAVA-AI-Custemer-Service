package com.rootbridge.zhixiang.aiservioce.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 会话记录统一查询（只读，跨 AI 智能客服与人工客服）。
 * <p>
 * 数据来源为同一 MySQL 库：{@code ai_chat_session/ai_chat_message}（AI 会话）与
 * {@code human_chat_session/human_chat_message}（人工客服会话），客户展示名关联 {@code sys_user}。
 * 由 {@code /api/session-records} 使用，访问控制见 {@code AdminRoleFilter}（需 sessions:view 权限）。
 */
@Repository
public class SessionRecordRepository {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 100;
    /** 详情最多返回的消息条数，避免超长会话拖慢响应 */
    private static final int MAX_DETAIL_MESSAGES = 1000;

    /**
     * 两类会话统一成相同列：type / session_id / user_id / user_name / agent_name / question /
     * last_message / status / message_count / created_at / updated_at。
     * 时间均为毫秒时间戳。
     * <p>
     * 注意：ai_chat_session / ai_chat_message 的字符列是 utf8mb4_general_ci，而
     * human_chat_* 与 sys_user 是 utf8mb4_0900_ai_ci，UNION 时统一显式 COLLATE 为 0900_ai_ci，
     * 避免 MySQL 8 报 "Illegal mix of collations for operation 'UNION'"。
     */
    private static final String UNION_SQL = """
            SELECT 'AI' COLLATE utf8mb4_0900_ai_ci AS type,
                   s.id COLLATE utf8mb4_0900_ai_ci AS session_id,
                   s.user_id COLLATE utf8mb4_0900_ai_ci AS user_id,
                   (COALESCE(NULLIF(u.nickname, ''), u.username, s.user_id COLLATE utf8mb4_0900_ai_ci)) COLLATE utf8mb4_0900_ai_ci AS user_name,
                   '' COLLATE utf8mb4_0900_ai_ci AS agent_name,
                   (s.title COLLATE utf8mb4_0900_ai_ci) AS question,
                   (COALESCE((SELECT m.content FROM ai_chat_message m WHERE m.session_id = s.id ORDER BY m.id DESC LIMIT 1), '') COLLATE utf8mb4_0900_ai_ci) AS last_message,
                   (CASE WHEN s.message_count > 0 THEN 'DONE' ELSE 'EMPTY' END) COLLATE utf8mb4_0900_ai_ci AS status,
                   s.message_count AS message_count,
                   s.created_at AS created_at,
                   s.updated_at AS updated_at
            FROM ai_chat_session s
            LEFT JOIN sys_user u ON u.id = CAST(s.user_id AS UNSIGNED)
            UNION ALL
            SELECT 'HUMAN' AS type,
                   h.id AS session_id,
                   CAST(h.user_id AS CHAR) AS user_id,
                   COALESCE(NULLIF(h.user_name, ''), NULLIF(u.nickname, ''), u.username, CAST(h.user_id AS CHAR)) AS user_name,
                   COALESCE(h.agent_name, '') AS agent_name,
                   COALESCE(h.question, '') AS question,
                   COALESCE(h.last_message, '') AS last_message,
                   h.status AS status,
                   h.message_count AS message_count,
                   h.created_at AS created_at,
                   COALESCE(h.closed_at, h.updated_at) AS updated_at
            FROM human_chat_session h
            LEFT JOIN sys_user u ON u.id = h.user_id
            """;

    private final JdbcTemplate jdbc;

    public SessionRecordRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 分页查询会话记录：keyword / type / status / startDate / endDate / page / size */
    public Map<String, Object> list(Map<String, String> params) {
        String type = normalizeType(params.get("type"), true);
        String status = normalizeStatus(params.get("status"));
        String keyword = trimToNull(params.get("keyword"));
        Long startMs = parseDate(params.get("startDate"), false);
        Long endMsExclusive = parseDate(params.get("endDate"), true);

        int page = parsePositiveInt(params.get("page"), 1);
        int size = parsePositiveInt(params.get("size"), DEFAULT_PAGE_SIZE);
        if (size > MAX_PAGE_SIZE) {
            size = MAX_PAGE_SIZE;
        }

        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (type != null) {
            where.append(" AND t.type = ?");
            args.add(type);
        }
        if (status != null) {
            switch (status) {
                case "OPEN" -> where.append(" AND t.status IN ('WAITING', 'ACTIVE')");
                case "ENDED" -> where.append(" AND t.status IN ('DONE', 'EMPTY', 'CLOSED')");
                default -> {
                    where.append(" AND t.status = ?");
                    args.add(status);
                }
            }
        }
        if (keyword != null) {
            String like = "%" + escapeLike(keyword) + "%";
            where.append(" AND (t.user_name LIKE ? OR t.question LIKE ? OR t.last_message LIKE ?"
                    + " OR t.agent_name LIKE ? OR t.session_id LIKE ?)");
            for (int i = 0; i < 5; i++) {
                args.add(like);
            }
        }
        if (startMs != null) {
            where.append(" AND t.created_at >= ?");
            args.add(startMs);
        }
        if (endMsExclusive != null) {
            where.append(" AND t.created_at < ?");
            args.add(endMsExclusive);
        }
        if (endMsExclusive != null && startMs != null && startMs >= endMsExclusive) {
            throw new IllegalArgumentException("开始日期不能晚于结束日期");
        }

        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM (" + UNION_SQL + ") t" + where, Long.class, args.toArray());
        long totalCount = total == null ? 0L : total;

        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((page - 1) * size);
        List<Map<String, Object>> records = jdbc.query(
                "SELECT * FROM (" + UNION_SQL + ") t" + where
                        + " ORDER BY t.updated_at DESC, t.session_id DESC LIMIT ? OFFSET ?",
                (rs, i) -> {
                    String rowType = rs.getString("type");
                    String rowStatus = rs.getString("status");
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("type", rowType);
                    m.put("typeLabel", "AI".equals(rowType) ? "AI" : "人工");
                    m.put("sessionId", rs.getString("session_id"));
                    m.put("userId", rs.getString("user_id"));
                    m.put("userName", rs.getString("user_name"));
                    m.put("agentName", rs.getString("agent_name"));
                    m.put("question", nullToEmpty(rs.getString("question")));
                    m.put("lastMessage", nullToEmpty(rs.getString("last_message")));
                    m.put("status", rowStatus);
                    m.put("statusLabel", statusLabel(rowStatus));
                    m.put("messageCount", rs.getInt("message_count"));
                    m.put("createdAt", rs.getLong("created_at"));
                    m.put("updatedAt", rs.getLong("updated_at"));
                    return m;
                },
                pageArgs.toArray());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("records", records);
        data.put("total", totalCount);
        data.put("page", page);
        data.put("size", size);
        data.put("pages", totalCount == 0 ? 0 : (totalCount + size - 1) / size);
        return data;
    }

    /** 会话详情（含完整对话消息）；不存在返回 null */
    public Map<String, Object> detail(String typeRaw, String sessionIdRaw) {
        String type = normalizeType(typeRaw, false);
        String sessionId = trimToNull(sessionIdRaw);
        if (sessionId == null) {
            throw new IllegalArgumentException("缺少会话编号");
        }
        return "AI".equals(type) ? aiDetail(sessionId) : humanDetail(sessionId);
    }

    private Map<String, Object> aiDetail(String sessionId) {
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT s.id, s.user_id, s.title, s.message_count, s.created_at, s.updated_at,"
                        + " COALESCE(NULLIF(u.nickname, ''), u.username, s.user_id) AS user_name"
                        + " FROM ai_chat_session s LEFT JOIN sys_user u ON u.id = CAST(s.user_id AS UNSIGNED)"
                        + " WHERE s.id = ?",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("type", "AI");
                    m.put("typeLabel", "AI");
                    m.put("sessionId", rs.getString("id"));
                    m.put("userId", rs.getString("user_id"));
                    m.put("userName", rs.getString("user_name"));
                    m.put("agentName", "");
                    m.put("question", nullToEmpty(rs.getString("title")));
                    m.put("status", rs.getInt("message_count") > 0 ? "DONE" : "EMPTY");
                    m.put("statusLabel", statusLabel(m.get("status").toString()));
                    m.put("messageCount", rs.getInt("message_count"));
                    m.put("createdAt", rs.getLong("created_at"));
                    m.put("updatedAt", rs.getLong("updated_at"));
                    m.put("acceptedAt", null);
                    m.put("closedAt", null);
                    m.put("endedBy", null);
                    m.put("aiConversationId", rs.getString("id"));
                    return m;
                },
                sessionId);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> data = rows.get(0);
        String userName = String.valueOf(data.get("userName"));
        List<Map<String, Object>> messages = jdbc.query(
                "SELECT id, role, content, error, model, created_at FROM ai_chat_message"
                        + " WHERE session_id = ? ORDER BY id ASC LIMIT ?",
                (rs, i) -> {
                    String role = rs.getString("role");
                    boolean assistant = "assistant".equalsIgnoreCase(role);
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("senderRole", assistant ? "ai" : ("user".equalsIgnoreCase(role) ? "user" : role));
                    m.put("senderName", assistant ? "AI 助手" : userName);
                    m.put("content", nullToEmpty(rs.getString("content")));
                    m.put("error", rs.getInt("error") != 0);
                    m.put("model", rs.getString("model"));
                    m.put("createdAt", rs.getLong("created_at"));
                    return m;
                },
                sessionId, MAX_DETAIL_MESSAGES);
        data.put("messages", messages);
        return data;
    }

    private Map<String, Object> humanDetail(String sessionId) {
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT h.id, h.user_id, h.user_name, h.agent_id, h.agent_name, h.question, h.last_message,"
                        + " h.status, h.message_count, h.created_at, h.accepted_at, h.closed_at, h.updated_at,"
                        + " h.ended_by, h.ai_conversation_id,"
                        + " COALESCE(NULLIF(h.user_name, ''), NULLIF(u.nickname, ''), u.username, CAST(h.user_id AS CHAR)) AS display_user_name"
                        + " FROM human_chat_session h LEFT JOIN sys_user u ON u.id = h.user_id"
                        + " WHERE h.id = ?",
                (rs, i) -> {
                    String status = rs.getString("status");
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("type", "HUMAN");
                    m.put("typeLabel", "人工");
                    m.put("sessionId", rs.getString("id"));
                    m.put("userId", rs.getString("user_id"));
                    m.put("userName", rs.getString("display_user_name"));
                    m.put("agentId", rs.getObject("agent_id") == null ? null : rs.getLong("agent_id"));
                    m.put("agentName", nullToEmpty(rs.getString("agent_name")));
                    m.put("question", nullToEmpty(rs.getString("question")));
                    m.put("lastMessage", nullToEmpty(rs.getString("last_message")));
                    m.put("status", status);
                    m.put("statusLabel", statusLabel(status));
                    m.put("messageCount", rs.getInt("message_count"));
                    m.put("createdAt", rs.getLong("created_at"));
                    long accepted = rs.getLong("accepted_at");
                    m.put("acceptedAt", rs.wasNull() ? null : accepted);
                    long closed = rs.getLong("closed_at");
                    m.put("closedAt", rs.wasNull() ? null : closed);
                    m.put("updatedAt", rs.getLong("updated_at"));
                    m.put("endedBy", rs.getString("ended_by"));
                    m.put("aiConversationId", rs.getString("ai_conversation_id"));
                    return m;
                },
                sessionId);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> data = rows.get(0);
        String userName = String.valueOf(data.get("userName"));
        List<Map<String, Object>> messages = jdbc.query(
                "SELECT id, sender_role, sender_id, sender_name, content, created_at FROM human_chat_message"
                        + " WHERE session_id = ? ORDER BY id ASC LIMIT ?",
                (rs, i) -> {
                    String role = rs.getString("sender_role");
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("senderRole", role);
                    String senderName = rs.getString("sender_name");
                    if (senderName == null || senderName.isBlank()) {
                        senderName = switch (role == null ? "" : role) {
                            case "user" -> userName;
                            case "agent" -> "人工客服";
                            default -> "系统";
                        };
                    }
                    m.put("senderName", senderName);
                    m.put("content", nullToEmpty(rs.getString("content")));
                    m.put("createdAt", rs.getLong("created_at"));
                    return m;
                },
                sessionId, MAX_DETAIL_MESSAGES);
        data.put("messages", messages);
        return data;
    }

    // ==================== 工具 ====================

    private static String normalizeType(String raw, boolean nullable) {
        String v = trimToNull(raw);
        if (v == null) {
            if (nullable) {
                return null;
            }
            throw new IllegalArgumentException("缺少会话类型（AI / HUMAN）");
        }
        String upper = v.toUpperCase(Locale.ROOT);
        if ("AI".equals(upper) || "HUMAN".equals(upper)) {
            return upper;
        }
        throw new IllegalArgumentException("未知的会话类型：" + raw + "（仅支持 AI / HUMAN）");
    }

    private static String normalizeStatus(String raw) {
        String v = trimToNull(raw);
        if (v == null) {
            return null;
        }
        String upper = v.toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "OPEN", "ENDED", "WAITING", "ACTIVE", "DONE", "CLOSED", "EMPTY" -> upper;
            default -> throw new IllegalArgumentException("未知的状态：" + raw);
        };
    }

    private static Long parseDate(String raw, boolean endExclusive) {
        String v = trimToNull(raw);
        if (v == null) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(v);
            if (endExclusive) {
                date = date.plusDays(1);
            }
            return date.atStartOfDay(ZONE).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("日期格式应为 yyyy-MM-dd：" + raw);
        }
    }

    private static int parsePositiveInt(String raw, int fallback) {
        String v = trimToNull(raw);
        if (v == null) {
            return fallback;
        }
        try {
            int n = Integer.parseInt(v);
            return Math.max(1, n);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("分页参数必须为整数：" + raw);
        }
    }

    private static String statusLabel(String status) {
        if (status == null) {
            return "未知";
        }
        return switch (status.toUpperCase(Locale.ROOT)) {
            case "WAITING" -> "排队中";
            case "ACTIVE" -> "进行中";
            case "DONE" -> "已完成";
            case "EMPTY" -> "未开始";
            case "CLOSED" -> "已结束";
            default -> status;
        };
    }

    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
