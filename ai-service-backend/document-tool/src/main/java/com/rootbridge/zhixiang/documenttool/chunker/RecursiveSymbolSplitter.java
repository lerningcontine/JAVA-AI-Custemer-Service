package com.rootbridge.zhixiang.documenttool.chunker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 经典「符号递归切块」（Recursive Character / Symbol Text Splitter，LangChain 同源思路）：
 * 1) 按分隔符列表由粗到细递归拆分：段落 -> 换行 -> 中文句末标点 -> 英文句末标点 -> 逗号 -> 空格 -> 单字符；
 * 2) 分隔符保留在前一段末尾，因此合并后完整还原原文；
 * 3) 将小片段尽量合并到不超过 chunkSize 的块；
 * 4) 按 chunkOverlap 从上块尾部优先在符号边界处取重叠内容拼接到下块。
 */
@Slf4j
@Component
public class RecursiveSymbolSplitter {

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
        List<String> separators = normalizeSeparators(options.separators());
        String source = options.normalize() ? normalizeText(text) : text;
        if (source.isEmpty()) {
            return Collections.emptyList();
        }

        List<String> pieces = splitRecursive(source, chunkSize, separators);
        List<String> merged = applyOverlap(pieces, chunkSize, overlap, separators);

        List<Chunk> chunks = new ArrayList<>(merged.size());
        int cursor = 0;
        for (int i = 0; i < merged.size(); i++) {
            String piece = merged.get(i);
            int start = source.indexOf(piece, cursor);
            if (start < 0) {
                start = Math.min(cursor, Math.max(0, source.length() - piece.length()));
            }
            int end = Math.min(source.length(), start + piece.length());
            chunks.add(new Chunk(i, start, end, piece.length(), piece));
            cursor = start + Math.max(1, piece.length() - overlap);
        }
        return chunks;
    }

    /** 递归拆分：当前分隔符切不开（片段仍超长）时，用下一级更细的分隔符继续切 */
    private List<String> splitRecursive(String text, int chunkSize, List<String> separators) {
        if (text.length() <= chunkSize) {
            return List.of(text);
        }
        if (separators.isEmpty()) {
            return hardSplit(text, chunkSize);
        }
        String separator = separators.get(0);
        if (separator.isEmpty()) {
            // 最后一级兜底：按码点切成 chunkSize 长度的硬块
            return hardSplit(text, chunkSize);
        }
        List<String> splits = splitKeepSeparator(text, separator);
        List<String> result = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();

        for (String split : splits) {
            if (split.length() <= chunkSize) {
                if (buffer.length() + split.length() > chunkSize && buffer.length() > 0) {
                    result.add(buffer.toString());
                    buffer.setLength(0);
                }
                buffer.append(split);
            } else {
                if (buffer.length() > 0) {
                    result.add(buffer.toString());
                    buffer.setLength(0);
                }
                result.addAll(splitRecursive(split, chunkSize, separators.subList(1, separators.size())));
            }
        }
        if (buffer.length() > 0) {
            result.add(buffer.toString());
        }
        return result;
    }

    /** 按分隔符切分，并把分隔符保留在前一片末尾，保证可无损拼接 */
    private List<String> splitKeepSeparator(String text, String separator) {
        List<String> parts = new ArrayList<>();
        int from = 0;
        while (from < text.length()) {
            int idx = text.indexOf(separator, from);
            if (idx < 0) {
                parts.add(text.substring(from));
                break;
            }
            int end = idx + separator.length();
            parts.add(text.substring(from, end));
            from = end;
        }
        return parts;
    }

    /** 按 Unicode 码点硬切，避免截断代理对（emoji、生僻字） */
    private List<String> hardSplit(String text, int maxLen) {
        List<String> parts = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int cpLen = Character.charCount(cp);
            if (sb.length() + cpLen > maxLen && sb.length() > 0) {
                parts.add(sb.toString());
                sb.setLength(0);
            }
            sb.appendCodePoint(cp);
            i += cpLen;
        }
        if (sb.length() > 0) {
            parts.add(sb.toString());
        }
        return parts;
    }

    /** 相邻块重叠：优先在符号边界处截取上一块尾部 */
    private List<String> applyOverlap(List<String> pieces, int chunkSize, int overlap, List<String> separators) {
        if (overlap == 0 || pieces.size() <= 1) {
            return pieces;
        }
        List<String> result = new ArrayList<>(pieces.size());
        String previous = "";
        for (String piece : pieces) {
            String head = "";
            if (!previous.isEmpty()) {
                head = selectTail(previous, overlap, separators);
                if (head.length() + piece.length() > chunkSize) {
                    int allowance = chunkSize - piece.length();
                    head = allowance > 0 ? selectTail(head, allowance, separators) : "";
                }
            }
            String combined = head + piece;
            result.add(combined);
            previous = combined;
        }
        return result;
    }

    private String selectTail(String text, int maxLen, List<String> separators) {
        if (maxLen <= 0 || text.isEmpty()) {
            return "";
        }
        if (text.length() <= maxLen) {
            return text;
        }
        int from = Math.max(0, text.length() - maxLen);
        if (from > 0 && Character.isLowSurrogate(text.charAt(from))) {
            from++;
        }
        int to = text.length();
        if (to > from && Character.isHighSurrogate(text.charAt(to - 1))) {
            to--;
        }
        String tail = text.substring(from, to);
        int bestEnd = -1;
        for (String sep : separators) {
            if (sep.isEmpty()) {
                continue;
            }
            int idx = tail.lastIndexOf(sep);
            while (idx > 0 && idx + sep.length() == tail.length()) {
                idx = tail.lastIndexOf(sep, idx - 1);
            }
            if (idx > 0) {
                bestEnd = Math.max(bestEnd, idx + sep.length());
            }
        }
        return bestEnd > 0 ? tail.substring(bestEnd) : tail;
    }

    private List<String> normalizeSeparators(List<String> separators) {
        if (separators == null || separators.isEmpty()) {
            return SplitOptions.DEFAULT_SEPARATORS;
        }
        List<String> canonical = new ArrayList<>();
        for (String s : separators) {
            if (s != null && !canonical.contains(s)) {
                canonical.add(s);
            }
        }
        // 保证末尾有空串作为最终单字符兜底，避免超长无标点文本无法切开
        if (!canonical.contains("")) {
            canonical.add("");
        }
        return canonical;
    }

    /** 统一换行、压缩连续空行与行尾空白 */
    public String normalizeText(String text) {
        return TextNormalizer.normalize(text);
    }
}
