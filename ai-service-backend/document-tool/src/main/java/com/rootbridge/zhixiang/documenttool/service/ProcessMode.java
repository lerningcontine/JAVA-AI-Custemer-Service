package com.rootbridge.zhixiang.documenttool.service;

/** 处理类型：只提取内容，或提取后按所选策略切块 */
public enum ProcessMode {

    EXTRACT_ONLY("extract_only"),
    EXTRACT_AND_CHUNK("extract_and_chunk");

    private final String code;

    ProcessMode(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public static ProcessMode from(String value) {
        if (value == null || value.isBlank()) {
            return EXTRACT_AND_CHUNK;
        }
        for (ProcessMode mode : values()) {
            if (mode.code.equalsIgnoreCase(value.trim()) || mode.name().equalsIgnoreCase(value.trim())) {
                return mode;
            }
        }
        throw new IllegalArgumentException("不支持的处理类型 mode：" + value
                + "，可选：extract_only（只提取）、extract_and_chunk（提取并切块）");
    }
}
