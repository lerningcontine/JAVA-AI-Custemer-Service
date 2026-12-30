package com.rootbridge.zhixiang.aiservioce.vector;

/**
 * 资料密级：L1 最高（绝密）→ L4 最低（公开），rank 数字越小越机密。
 * 创建资料时必须指定，未指定默认 L4；所有切块继承所属资料的密级。
 * 检索过滤规则：调用方给出可访问密级 clearance，仅返回 level.rank >= clearance.rank 的切块
 * （例如 clearance=L2 可访问 L2/L3/L4，不可访问 L1）。
 */
public enum DataLevel {

    L1("绝密", 1),
    L2("机密", 2),
    L3("内部", 3),
    L4("公开", 4);

    /** 未指定时的默认密级 */
    public static final DataLevel DEFAULT = L4;

    private final String label;
    private final int rank;

    DataLevel(String label, int rank) {
        this.label = label;
        this.rank = rank;
    }

    public String label() {
        return label;
    }

    public int rank() {
        return rank;
    }

    /** 解析密级；空白返回 null（表示不指定 / 不过滤）；非法值抛 400 */
    public static DataLevel parseNullable(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String code = raw.trim().toUpperCase();
        for (DataLevel l : values()) {
            if (l.name().equals(code)) {
                return l;
            }
        }
        throw new IllegalArgumentException("资料等级必须是 L1 / L2 / L3 / L4 之一");
    }

    /** 解析密级；未指定时返回默认 L4 */
    public static DataLevel parseOrDefault(String raw) {
        DataLevel l = parseNullable(raw);
        return l == null ? DEFAULT : l;
    }

    /** 按已存储的 code 取密级；历史数据缺失时按默认 L4 处理 */
    public static DataLevel fromStored(String code) {
        try {
            return code == null ? DEFAULT : valueOf(code.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return DEFAULT;
        }
    }

    /** clearance 是否可访问 docLevel：密级不高于自身（rank 更大）才可访问 */
    public static boolean accessible(DataLevel clearance, DataLevel docLevel) {
        return clearance == null || docLevel.rank() >= clearance.rank();
    }

    /**
     * 把调用方请求的可访问密级收敛到身份允许的上限：
     * requested 为空时取 maxAllowed；requested 高于上限（rank 更小）时收敛为 maxAllowed。
     * 例：普通用户 maxAllowed=L4，请求 L1 仍只能按 L4 检索；管理员 maxAllowed=L1，默认即可检索全部。
     */
    public static DataLevel clamp(DataLevel requested, DataLevel maxAllowed) {
        if (maxAllowed == null) {
            return requested;
        }
        if (requested == null) {
            return maxAllowed;
        }
        return requested.rank() < maxAllowed.rank() ? maxAllowed : requested;
    }
}
