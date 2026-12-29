package com.rootbridge.zhixiang.documenttool.chunker;

import java.util.List;

/** 切块参数 */
public record SplitOptions(
        int chunkSize,
        int chunkOverlap,
        List<String> separators,
        boolean normalize
) {
    public static final List<String> DEFAULT_SEPARATORS = List.of(
            "\n\n", "\n", "。", "！", "？", "；", "，", ". ", ".", "! ", "?", "; ", ", ", " ", "");
}
