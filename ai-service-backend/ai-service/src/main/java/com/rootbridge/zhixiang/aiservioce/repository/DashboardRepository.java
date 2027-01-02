package com.rootbridge.zhixiang.aiservioce.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 工作台运营统计（只读，真实数据）。
 * <p>
 * 数据来源：{@code ai_chat_session/ai_chat_message}（AI 会话与回复耗时）与
 * {@code human_chat_session}（人工客服会话），统一按 Asia/Shanghai 自然日统计。
 * 由 {@code GET /api/dashboard/overview} 使用，访问控制见 {@code AdminRoleFilter}（需 sessions:view 权限）。
 *
 * <p>统计口径：
 * <ul>
 *   <li>今日会话：当日新建的 AI 会话数 + 人工客服会话数（对比昨日）</li>
 *   <li>活跃用户：当日在两类会话中出现过的去重客户数（对比昨日）</li>
 *   <li>AI 解决率：当日有效 AI 会话（已产生消息）中未转人工的比例（对比昨日，单位：个百分点）</li>
 *   <li>平均响应：当日 AI 成功回复消息的平均耗时 latency_ms（对比昨日，越低越好）</li>
 * </ul>
 */
@Repository
public class DashboardRepository {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** 趋势图展示最近 7 天（含今天） */
    private static final int TREND_DAYS = 7;
    private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("MM-dd");
    private static final String[] WEEKDAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private final JdbcTemplate jdbc;

    public DashboardRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> overview() {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate yesterday = today.minusDays(1);
        long todayStart = startOf(today);
        long tomorrowStart = startOf(today.plusDays(1));
        long yesterdayStart = startOf(yesterday);

        // ---------- 今日 / 昨日基础数据 ----------
        long aiToday = countAiSessions(todayStart, tomorrowStart);
        long humanToday = countHumanSessions(todayStart, tomorrowStart);
        long aiYesterday = countAiSessions(yesterdayStart, todayStart);
        long humanYesterday = countHumanSessions(yesterdayStart, todayStart);

        long usersToday = activeUsers(todayStart, tomorrowStart);
        long usersYesterday = activeUsers(yesterdayStart, todayStart);

        long answeredToday = aiAnswered(todayStart, tomorrowStart);
        long resolvedToday = aiResolved(todayStart, tomorrowStart);
        long answeredYesterday = aiAnswered(yesterdayStart, todayStart);
        long resolvedYesterday = aiResolved(yesterdayStart, todayStart);
        Double rateToday = answeredToday == 0 ? null : resolvedToday * 100.0 / answeredToday;
        Double rateYesterday = answeredYesterday == 0 ? null : resolvedYesterday * 100.0 / answeredYesterday;

        Double latencyToday = avgLatencyMs(todayStart, tomorrowStart);
        Double latencyYesterday = avgLatencyMs(yesterdayStart, todayStart);

        // ---------- 统计卡片 ----------
        List<Map<String, Object>> stats = new ArrayList<>();
        stats.add(stat("sessions", "今日会话", String.valueOf(aiToday + humanToday),
                "AI " + aiToday + " · 人工 " + humanToday,
                "今日新建的 AI 会话与人工客服会话总数",
                countTrend(aiToday + humanToday, aiYesterday + humanYesterday)));
        stats.add(stat("users", "今日活跃用户", String.valueOf(usersToday),
                "AI 会话 " + distinctAiUsers(todayStart, tomorrowStart) + " 人 · 人工会话 " + distinctHumanUsers(todayStart, tomorrowStart) + " 人",
                "今日在 AI 或人工客服产生过会话的去重客户数",
                countTrend(usersToday, usersYesterday)));
        stats.add(stat("resolve", "AI 解决率", rateToday == null ? "—" : fmt(rateToday, 1) + "%",
                answeredToday == 0 ? "今日暂无 AI 会话" : resolvedToday + " / " + answeredToday + " 条未转人工",
                "当日已产生消息的 AI 会话中，未转接人工客服的比例",
                rateTrend(rateToday, rateYesterday)));
        stats.add(stat("response", "平均响应", latencyToday == null ? "—" : fmt(latencyToday / 1000.0, 2) + " s",
                latencyToday == null ? "今日暂无 AI 回复" : "今日 AI 回复平均耗时",
                "当日 AI 成功回复的平均耗时（越低越好）",
                latencyTrend(latencyToday, latencyYesterday)));

        // ---------- 最近 7 天趋势 ----------
        Map<String, Object> trend = trend(today, tomorrowStart);

        Map<String, Object> todayInfo = new LinkedHashMap<>();
        todayInfo.put("date", today.toString());
        todayInfo.put("aiSessions", aiToday);
        todayInfo.put("humanSessions", humanToday);
        todayInfo.put("totalSessions", aiToday + humanToday);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("today", todayInfo);
        data.put("stats", stats);
        data.put("trend", trend);
        return data;
    }

    // ==================== 指标查询 ====================

    private long countAiSessions(long start, long end) {
        return count("SELECT COUNT(*) FROM ai_chat_session WHERE created_at >= ? AND created_at < ?", start, end);
    }

    private long countHumanSessions(long start, long end) {
        return count("SELECT COUNT(*) FROM human_chat_session WHERE created_at >= ? AND created_at < ?", start, end);
    }

    private long activeUsers(long start, long end) {
        Set<String> users = new HashSet<>();
        jdbc.query("SELECT DISTINCT user_id FROM ai_chat_session WHERE created_at >= ? AND created_at < ?",
                rs -> {
                    String v = rs.getString(1);
                    if (v != null && !v.isBlank()) {
                        users.add(v.trim());
                    }
                }, start, end);
        jdbc.query("SELECT DISTINCT CAST(user_id AS CHAR) FROM human_chat_session WHERE created_at >= ? AND created_at < ?",
                rs -> {
                    String v = rs.getString(1);
                    if (v != null && !v.isBlank()) {
                        users.add(v.trim());
                    }
                }, start, end);
        return users.size();
    }

    private long distinctAiUsers(long start, long end) {
        Long n = jdbc.queryForObject(
                "SELECT COUNT(DISTINCT user_id) FROM ai_chat_session WHERE created_at >= ? AND created_at < ?",
                Long.class, start, end);
        return n == null ? 0 : n;
    }

    private long distinctHumanUsers(long start, long end) {
        Long n = jdbc.queryForObject(
                "SELECT COUNT(DISTINCT user_id) FROM human_chat_session WHERE created_at >= ? AND created_at < ?",
                Long.class, start, end);
        return n == null ? 0 : n;
    }

    /** 已产生消息的 AI 会话数 */
    private long aiAnswered(long start, long end) {
        return count("SELECT COUNT(*) FROM ai_chat_session WHERE created_at >= ? AND created_at < ? AND message_count > 0",
                start, end);
    }

    /** 由 AI 独立完成、未转接人工客服的会话数（human_chat_session.ai_conversation_id 指向 AI 会话） */
    private long aiResolved(long start, long end) {
        return count("SELECT COUNT(*) FROM ai_chat_session s"
                        + " WHERE s.created_at >= ? AND s.created_at < ? AND s.message_count > 0"
                        + " AND NOT EXISTS (SELECT 1 FROM human_chat_session h"
                        + " WHERE h.ai_conversation_id COLLATE utf8mb4_general_ci = s.id)",
                start, end);
    }

    /** AI 成功回复的平均耗时（毫秒）；无数据返回 null */
    private Double avgLatencyMs(long start, long end) {
        return jdbc.queryForObject(
                "SELECT AVG(latency_ms) FROM ai_chat_message"
                        + " WHERE role = 'assistant' AND error = 0 AND latency_ms IS NOT NULL"
                        + " AND created_at >= ? AND created_at < ?",
                Double.class, start, end);
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    // ==================== 趋势 ====================

    private Map<String, Object> trend(LocalDate today, long tomorrowStart) {
        LocalDate from = today.minusDays(TREND_DAYS - 1);
        long fromStart = startOf(from);

        long[] ai = new long[TREND_DAYS];
        long[] human = new long[TREND_DAYS];

        List<Object[]> rows = jdbc.query(
                "SELECT created_at, 'AI' AS t FROM ai_chat_session WHERE created_at >= ? AND created_at < ?"
                        + " UNION ALL"
                        + " SELECT created_at, 'HUMAN' AS t FROM human_chat_session WHERE created_at >= ? AND created_at < ?",
                (rs, i) -> new Object[]{rs.getLong(1), rs.getString(2)},
                fromStart, tomorrowStart, fromStart, tomorrowStart);
        for (Object[] row : rows) {
            long ts = (Long) row[0];
            LocalDate day = Instant.ofEpochMilli(ts).atZone(ZONE).toLocalDate();
            int idx = (int) ChronoUnit.DAYS.between(from, day);
            if (idx < 0 || idx >= TREND_DAYS) {
                continue;
            }
            if ("AI".equals(row[1])) {
                ai[idx]++;
            } else {
                human[idx]++;
            }
        }

        List<String> days = new ArrayList<>();
        List<String> weekdays = new ArrayList<>();
        List<Long> aiList = new ArrayList<>();
        List<Long> humanList = new ArrayList<>();
        long aiTotal = 0;
        long humanTotal = 0;
        for (int i = 0; i < TREND_DAYS; i++) {
            LocalDate d = from.plusDays(i);
            days.add(DAY_LABEL.format(d));
            weekdays.add(weekdayOf(d.getDayOfWeek()));
            aiList.add(ai[i]);
            humanList.add(human[i]);
            aiTotal += ai[i];
            humanTotal += human[i];
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("days", days);
        data.put("weekdays", weekdays);
        data.put("aiSessions", aiList);
        data.put("humanSessions", humanList);
        data.put("aiTotal", aiTotal);
        data.put("humanTotal", humanTotal);
        data.put("total", aiTotal + humanTotal);
        data.put("rangeLabel", DAY_LABEL.format(from) + " ~ " + DAY_LABEL.format(today));
        return data;
    }

    private static String weekdayOf(DayOfWeek dow) {
        return WEEKDAYS[dow.getValue() - 1];
    }

    // ==================== 卡片与趋势文案 ====================

    private static Map<String, Object> stat(String key, String title, String value, String hint, String tip, String[] trend) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("title", title);
        m.put("value", value);
        m.put("hint", hint);
        m.put("tip", tip);
        m.put("trendText", trend[0]);
        m.put("tone", trend[1]);
        return m;
    }

    /** 数量类环比：[文案, 语义色 good/bad/flat] */
    private static String[] countTrend(long today, long yesterday) {
        if (yesterday == 0) {
            return today == 0
                    ? new String[]{"与昨日持平", "flat"}
                    : new String[]{"昨日无数据", "flat"};
        }
        double pct = (today - yesterday) * 100.0 / yesterday;
        if (Math.abs(pct) < 0.05) {
            return new String[]{"与昨日持平", "flat"};
        }
        return new String[]{"较昨日 " + (pct > 0 ? "+" : "-") + fmt(Math.abs(pct), 1) + "%", pct > 0 ? "good" : "bad"};
    }

    /** 比率类环比（单位：个百分点） */
    private static String[] rateTrend(Double today, Double yesterday) {
        if (today == null) {
            return new String[]{"今日暂无 AI 会话", "flat"};
        }
        if (yesterday == null) {
            return new String[]{"昨日无数据", "flat"};
        }
        double diff = today - yesterday;
        if (Math.abs(diff) < 0.05) {
            return new String[]{"与昨日持平", "flat"};
        }
        return new String[]{"较昨日 " + (diff > 0 ? "+" : "-") + fmt(Math.abs(diff), 1) + " 个百分点", diff > 0 ? "good" : "bad"};
    }

    /** 耗时类环比（毫秒入参，展示为秒；越低越好） */
    private static String[] latencyTrend(Double today, Double yesterday) {
        if (today == null) {
            return new String[]{"今日暂无 AI 回复", "flat"};
        }
        if (yesterday == null) {
            return new String[]{"昨日无数据", "flat"};
        }
        double diffSec = (today - yesterday) / 1000.0;
        if (Math.abs(diffSec) < 0.005) {
            return new String[]{"与昨日持平", "flat"};
        }
        return new String[]{"较昨日 " + (diffSec > 0 ? "+" : "-") + fmt(Math.abs(diffSec), 2) + " s", diffSec < 0 ? "good" : "bad"};
    }

    private static String fmt(double value, int scale) {
        return String.format(Locale.ROOT, "%." + scale + "f", value);
    }

    private static long startOf(LocalDate date) {
        return date.atStartOfDay(ZONE).toInstant().toEpochMilli();
    }
}
