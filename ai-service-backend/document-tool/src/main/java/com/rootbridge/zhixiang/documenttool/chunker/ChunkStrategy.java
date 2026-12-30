package com.rootbridge.zhixiang.documenttool.chunker;

/** 切块策略：符号递归固定长度切块 / 滑动窗口重叠切片 */
public enum ChunkStrategy {

    RECURSIVE_SYMBOL("recursive_symbol"),
    OVERLAP_WINDOW("overlap_window");

    private final String code;

    ChunkStrategy(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public static ChunkStrategy from(String value) {
        if (value == null || value.isBlank()) {
            return RECURSIVE_SYMBOL;
        }
        for (ChunkStrategy strategy : values()) {
            if (strategy.code.equalsIgnoreCase(value.trim()) || strategy.name().equalsIgnoreCase(value.trim())) {
                return strategy;
            }
        }
        throw new IllegalArgumentException("不支持的切块策略 strategy：" + value
                + "，可选：recursive_symbol（符号递归固定长度）、overlap_window（滑动窗口重叠切片）");
    }
}
