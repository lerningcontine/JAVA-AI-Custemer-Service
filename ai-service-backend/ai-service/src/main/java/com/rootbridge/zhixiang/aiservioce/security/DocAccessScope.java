package com.rootbridge.zhixiang.aiservioce.security;

import com.rootbridge.zhixiang.aiservioce.model.DataLevel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 文档访问范围（值对象）：统一表示「本次请求可访问哪些资料等级」。
 * <p>
 * 取代旧实现中并存的两种语义——单值 clearance（层级上限，只能表达 L2→L2/L3/L4）与
 * allowedLevels（任意子集）——所有访问判定（检索下推、参考详情校验、状态展示）都以本对象为准：
 * <ul>
 *   <li>{@link #unrestricted()}：不限制等级，仅用于管理端检索测试等内部场景；</li>
 *   <li>{@link #of(Collection)} / {@link #fromCodes(Collection)}：受限于某个等级集合（如角色勾选 L3、L4，
 *       或非连续集合 L1、L4），空集合表示无任何访问权限（默认拒绝）；</li>
 *   <li>{@link #narrowTo(DataLevel)}：把调用方本次请求的「密级上限」再收窄，只能收窄、不能扩大。</li>
 * </ul>
 * 不可变、线程安全。
 */
public final class DocAccessScope {

    private static final DocAccessScope UNRESTRICTED = new DocAccessScope(false, EnumSet.noneOf(DataLevel.class));
    private static final DocAccessScope EMPTY = new DocAccessScope(true, EnumSet.noneOf(DataLevel.class));

    /** restricted=false 表示不限等级；restricted=true 时 levels 为可访问等级集合（空集合 = 无权限） */
    private final boolean restricted;
    private final Set<DataLevel> levels;

    private DocAccessScope(boolean restricted, EnumSet<DataLevel> levels) {
        this.restricted = restricted;
        this.levels = restricted ? Collections.unmodifiableSet(EnumSet.copyOf(levels)) : Set.of();
    }

    /** 不限制等级（内部检索测试等场景） */
    public static DocAccessScope unrestricted() {
        return UNRESTRICTED;
    }

    /** 任意等级集合；null 表示不限制，空集合（或仅含 null）表示无任何访问权限 */
    public static DocAccessScope of(Collection<DataLevel> levels) {
        if (levels == null) {
            return UNRESTRICTED;
        }
        EnumSet<DataLevel> set = EnumSet.noneOf(DataLevel.class);
        for (DataLevel level : levels) {
            if (level != null) {
                set.add(level);
            }
        }
        return set.isEmpty() ? EMPTY : new DocAccessScope(true, set);
    }

    /** 按旧版层级密级展开（L2 → L2/L3/L4）；null 表示不限制 */
    public static DocAccessScope ofClearance(DataLevel clearance) {
        if (clearance == null) {
            return UNRESTRICTED;
        }
        return of(DataLevel.accessibleLevels(clearance));
    }

    /**
     * 解析等级编码集合（支持逗号分隔字符串或字符串集合，忽略空白与非法项）。
     * 未解析出任何合法等级时返回「无权限」范围（保守默认拒绝，而非放开）。
     */
    public static DocAccessScope fromCodes(Collection<String> codes) {
        EnumSet<DataLevel> set = EnumSet.noneOf(DataLevel.class);
        if (codes != null) {
            for (String code : codes) {
                if (code == null) {
                    continue;
                }
                for (String part : code.split(",")) {
                    String c = part.trim().toUpperCase();
                    if (c.isEmpty()) {
                        continue;
                    }
                    for (DataLevel level : DataLevel.values()) {
                        if (level.name().equals(c)) {
                            set.add(level);
                            break;
                        }
                    }
                }
            }
        }
        return set.isEmpty() ? EMPTY : new DocAccessScope(true, set);
    }

    /** 是否不受等级限制 */
    public boolean isUnrestricted() {
        return !restricted;
    }

    /** 是否没有任何可访问等级（受限且集合为空） */
    public boolean isEmpty() {
        return restricted && levels.isEmpty();
    }

    /**
     * 可访问等级列表（按 L1 → L4 顺序）；不受限时返回 null，无权限时返回空列表。
     * 供向量检索下推（Milvus level in [...]）使用：null = 不生成等级过滤条件。
     */
    public List<DataLevel> levels() {
        if (!restricted) {
            return null;
        }
        return List.copyOf(levels);
    }

    /** 是否允许访问某个资料等级（集合精确匹配，不做层级推断） */
    public boolean permits(DataLevel docLevel) {
        if (!restricted) {
            return true;
        }
        return docLevel != null && levels.contains(docLevel);
    }

    /** 可访问范围内最高的等级（rank 最小，用作兼容展示字段 clearance）；不限或空范围返回 null */
    public DataLevel highest() {
        DataLevel best = null;
        for (DataLevel level : levels) {
            if (best == null || level.rank() < best.rank()) {
                best = level;
            }
        }
        return best;
    }

    /**
     * 按请求方本次指定的「密级上限」收窄：结果 = 当前范围 ∩ {@code cap 可访问的等级范围}。
     * cap 为空表示不额外收窄；不受限范围遇到 cap 则被收窄为 cap 的层级范围（L4 → 仅 L4）。
     * 例：角色 [L3,L4]，cap=L4 → [L4]；cap=L2 → [L3,L4]（L1 不在角色范围内，不会出现）。
     */
    public DocAccessScope narrowTo(DataLevel cap) {
        if (cap == null) {
            return this;
        }
        DocAccessScope ceiling = ofClearance(cap);
        if (!restricted) {
            return ceiling;
        }
        if (levels.isEmpty()) {
            return this;
        }
        EnumSet<DataLevel> next = EnumSet.noneOf(DataLevel.class);
        for (DataLevel level : levels) {
            if (ceiling.permits(level)) {
                next.add(level);
            }
        }
        return next.isEmpty() ? EMPTY : new DocAccessScope(true, next);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DocAccessScope other)) {
            return false;
        }
        return restricted == other.restricted && levels.equals(other.levels);
    }

    @Override
    public int hashCode() {
        return Objects.hash(restricted, levels);
    }

    @Override
    public String toString() {
        if (!restricted) {
            return "DocAccessScope[UNRESTRICTED]";
        }
        if (levels.isEmpty()) {
            return "DocAccessScope[NONE]";
        }
        List<String> codes = new ArrayList<>(levels.size());
        for (DataLevel level : levels) {
            codes.add(level.name());
        }
        return "DocAccessScope[" + String.join(",", codes) + "]";
    }
}
