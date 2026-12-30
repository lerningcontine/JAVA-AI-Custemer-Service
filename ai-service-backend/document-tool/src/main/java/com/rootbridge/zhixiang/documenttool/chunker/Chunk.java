package com.rootbridge.zhixiang.documenttool.chunker;

/** 切块结果：在原文本中的大致起止偏移、字符长度与文本 */
public record Chunk(int index, int start, int end, int length, String text) {
}
