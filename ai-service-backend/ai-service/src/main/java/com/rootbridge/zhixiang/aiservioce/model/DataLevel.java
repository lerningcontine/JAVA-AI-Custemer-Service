package com.rootbridge.zhixiang.aiservioce.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 资料密级枚举：L1 最高（绝密）→ L4 最低（公开），rank 数字越小越机密。
 * 资料等级设置在各知识类型上，其下文档继承类型等级；所有切块携带 level 元数据。
 * <p>
 * 本枚举只描述单个等级及旧版层级换算（{@link #accessible} / {@link #accessibleLevels}）。
 * 「本次请求可访问哪些等级」的任意子集语义与求交逻辑由
 * {@link com.rootbridge.zhixiang.aiservioce.security.DocAccessScope} 统一表达。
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

    /** 旧版「最高密级」按层级展开为可访问等级集合：L1→L1~L4、L2→L2~L4、L3→L3~L4、L4→L4；null 表示不过滤 */
    public static List<DataLevel> accessibleLevels(DataLevel clearance) {
        if (clearance == null) {
            return null;
        }
        List<DataLevel> result = new ArrayList<>();
        for (DataLevel l : values()) {
            if (accessible(clearance, l)) {
                result.add(l);
            }
        }
        return result;
    }
}
