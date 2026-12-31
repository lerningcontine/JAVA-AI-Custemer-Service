package com.rootbridge.zhixiang.userpermissions.support;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * 文档访问等级工具：L1 绝密（最高）→ L2 机密 → L3 内部 → L4 公开（最低）。
 * <p>
 * 角色在「角色管理 → 可访问文档等级」中可勾选任意一个或多个等级（如 L3、L4），
 * 对话检索时只返回等级在角色可访问集合内的切块；超级管理员固定可访问全部四个等级。
 * 旧版本仅保存了一个「最高密级」（L1 可访问 L1~L4、L2 可访问 L2~L4 ...），
 * 读取旧字段时用 {@link #expand(String)} 兼容展开。
 */
public final class DocLevels {

    public static final String DEFAULT = "L4";

    /** 全部等级，按密级从高到低排列 */
    public static final List<String> ALL = List.of("L1", "L2", "L3", "L4");

    private DocLevels() {
    }

    /** 校验并归一化单个等级编码；空白返回 null；非法值抛 IllegalArgumentException */
    public static String normalize(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String v = raw.trim().toUpperCase();
        if (!"L1".equals(v) && !"L2".equals(v) && !"L3".equals(v) && !"L4".equals(v)) {
            throw new IllegalArgumentException("文档等级必须是 L1 / L2 / L3 / L4 之一");
        }
        return v;
    }

    /**
     * 把前端提交的等级集合（数组或逗号分隔字符串）归一化为去重、按密级从高到低排序的列表。
     * 空白返回 null；非法值抛 IllegalArgumentException。
     */
    public static List<String> normalizeSet(Object raw) {
        if (raw == null) {
            return null;
        }
        List<String> items = new ArrayList<>();
        if (raw instanceof Collection<?> c) {
            for (Object o : c) {
                if (o != null) {
                    items.add(String.valueOf(o));
                }
            }
        } else {
            String s = String.valueOf(raw);
            for (String part : s.split("[,，\\s]+")) {
                if (!part.isEmpty()) {
                    items.add(part);
                }
            }
        }
        TreeSet<String> set = new TreeSet<>();
        for (String item : items) {
            String v = normalize(item);
            if (v != null) {
                set.add(v);
            }
        }
        if (set.isEmpty()) {
            return null;
        }
        List<String> result = new ArrayList<>();
        for (String level : ALL) {
            if (set.contains(level)) {
                result.add(level);
            }
        }
        return result;
    }

    /** 解析已落库的等级集合（逗号分隔，按显式集合语义，不做层级展开）；非法/空白返回 null */
    public static List<String> parse(String stored) {
        if (stored == null || stored.trim().isEmpty()) {
            return null;
        }
        List<String> result = new ArrayList<>();
        for (String part : stored.split(",")) {
            String v = normalize(part);
            if (v != null && !result.contains(v)) {
                result.add(v);
            }
        }
        if (result.isEmpty()) {
            return null;
        }
        // 按密级从高到低排序
        List<String> sorted = new ArrayList<>();
        for (String level : ALL) {
            if (result.contains(level)) {
                sorted.add(level);
            }
        }
        return sorted;
    }

    /** 旧版「最高密级」展开为可访问等级集合：L1→L1~L4、L2→L2~L4、L3→L3~L4、L4→L4 */
    public static List<String> expand(String clearance) {
        int start = rank(clearance);
        List<String> result = new ArrayList<>();
        for (String level : ALL) {
            if (rank(level) >= start) {
                result.add(level);
            }
        }
        return result.isEmpty() ? List.of(DEFAULT) : result;
    }

    /** 集合中的最高等级（可访问范围最大，rank 最小）；空集合返回 DEFAULT */
    public static String highest(Collection<String> levels) {
        String best = null;
        if (levels != null) {
            for (String level : levels) {
                String v = normalize(level);
                if (v == null) {
                    continue;
                }
                if (best == null || rank(v) < rank(best)) {
                    best = v;
                }
            }
        }
        return best == null ? DEFAULT : best;
    }

    /** 合并多个角色的等级集合（并集，按密级从高到低） */
    public static List<String> union(Collection<List<String>> levelSets) {
        boolean[] has = new boolean[5];
        boolean any = false;
        if (levelSets != null) {
            for (List<String> levels : levelSets) {
                if (levels == null) {
                    continue;
                }
                for (String level : levels) {
                    int r = rank(level);
                    if (r >= 1 && r <= 4) {
                        has[r] = true;
                        any = true;
                    }
                }
            }
        }
        if (!any) {
            return List.of(DEFAULT);
        }
        List<String> result = new ArrayList<>();
        for (String level : ALL) {
            if (has[rank(level)]) {
                result.add(level);
            }
        }
        return result;
    }

    /** 持久化格式：逗号分隔，如 L3,L4 */
    public static String join(Collection<String> levels) {
        if (levels == null || levels.isEmpty()) {
            return DEFAULT;
        }
        return String.join(",", levels);
    }

    /** 密级优先级：数值越小权限越大（L1 最大） */
    public static int rank(String level) {
        switch (level == null ? "" : level) {
            case "L1": return 1;
            case "L2": return 2;
            case "L3": return 3;
            case "L4": return 4;
            default: return 4;
        }
    }

    /** 两个密级取更宽松（可访问范围更大）的一个 */
    public static String max(String a, String b) {
        return rank(a) <= rank(b) ? (a == null ? DEFAULT : a) : (b == null ? DEFAULT : b);
    }

    public static String label(String level) {
        switch (level == null ? "" : level) {
            case "L1": return "绝密";
            case "L2": return "机密";
            case "L3": return "内部";
            case "L4": return "公开";
            default: return "";
        }
    }

    /** 等级列表的中文展示：L3 内部、L4 公开；空返回「无」 */
    public static String describe(Collection<String> levels) {
        if (levels == null || levels.isEmpty()) {
            return "无";
        }
        List<String> parts = new ArrayList<>();
        for (String level : levels) {
            parts.add(level + " " + label(level));
        }
        return String.join("、", parts);
    }

    public static List<String> all() {
        return Collections.unmodifiableList(ALL);
    }
}
