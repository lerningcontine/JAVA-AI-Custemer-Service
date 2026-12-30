package com.rootbridge.zhixiang.documenttool.chunker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 滑动窗口重叠切片（Fixed-size Overlapping Window Splitter）：
 * 1) 按码点固定窗口取 chunkSize 个字符，步长 step = chunkSize - chunkOverlap；
 * 2) 相邻块严格共享 chunkOverlap 个字符，前一块尾部与后一块头部完全一致；
 * 3) 不依赖标点符号与分隔符，适合日志、代码、连续文本等需要均匀窗口的场景；
 * 4) 以 Unicode 码点切分，不会截断 emoji 或生僻字的代理对，start/end 为原文本精确字符偏移。
 */
@Component
public class OverlapWindowSplitter {

    public List<Chunk> split(String text, SplitOptions options) {
        if (text == null || text.isEmpty()) {
            return Collections.emptyList();
        }
        int chunkSize = options.chunkSize();
        int overlap = options.chunkOverlap();
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("chunkSize 必须大于 0");
        }
        if (overlap < 0 || overlap >= chunkSize) {
            throw new IllegalArgumentException("chunkOverlap 必须 >= 0 且小于 chunkSize");
        }
        String source = options.normalize() ? TextNormalizer.normalize(text) : text;
        if (source.isEmpty()) {
            return Collections.emptyList();
        }

        int[] cps = source.codePoints().toArray();
        int[] charOffsets = new int[cps.length + 1];
        int pos = 0;
        for (int i = 0; i < cps.length; i++) {
            charOffsets[i] = pos;
            pos += Character.charCount(cps[i]);
        }
        charOffsets[cps.length] = pos;

        int step = chunkSize - overlap;
        List<Chunk> chunks = new ArrayList<>();
        for (int startCp = 0; startCp < cps.length; startCp += step) {
            int endCp = Math.min(cps.length, startCp + chunkSize);
            int start = charOffsets[startCp];
            int end = charOffsets[endCp];
            String piece = source.substring(start, end);
            chunks.add(new Chunk(chunks.size(), start, end, piece.length(), piece));
            if (endCp >= cps.length) {
                break;
            }
        }
        return chunks;
    }
}
