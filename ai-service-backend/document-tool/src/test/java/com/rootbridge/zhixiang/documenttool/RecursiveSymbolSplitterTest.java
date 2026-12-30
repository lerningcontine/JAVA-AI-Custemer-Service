package com.rootbridge.zhixiang.documenttool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rootbridge.zhixiang.documenttool.chunker.Chunk;
import com.rootbridge.zhixiang.documenttool.chunker.RecursiveSymbolSplitter;
import com.rootbridge.zhixiang.documenttool.chunker.SplitOptions;
import java.util.List;
import org.junit.jupiter.api.Test;

class RecursiveSymbolSplitterTest {

    private final RecursiveSymbolSplitter splitter = new RecursiveSymbolSplitter();

    @Test
    void splitsByChineseSymbolHierarchyWithOverlap() {
        String text = "第一段：公司规章制度适用于全体员工。员工应当遵守考勤与休假规定！"
                + "\n\n第二段：请假需提前提交申请；紧急情况可事后补办，但须提供证明。"
                + "\n\n第三段：保密义务不因离职而终止，违者按奖惩制度处理？";
        List<Chunk> chunks = splitter.split(text, new SplitOptions(50, 10, SplitOptions.DEFAULT_SEPARATORS, true));

        assertFalse(chunks.isEmpty());
        assertTrue(chunks.size() > 2, "应切成多个块，实际=" + chunks.size());
        for (Chunk c : chunks) {
            assertTrue(c.length() <= 50, "块长度不能超过 chunkSize: " + c.length());
            assertEquals(c.text().length(), c.length());
        }
        assertEquals(0, chunks.get(0).index());
        // 至少存在一处「上块尾部 = 下块头部」的重叠
        boolean hasOverlap = false;
        for (int i = 1; i < chunks.size(); i++) {
            String prev = chunks.get(i - 1).text();
            String curr = chunks.get(i).text();
            int max = Math.min(10, Math.min(prev.length(), curr.length()));
            for (int n = max; n >= 1; n--) {
                if (prev.endsWith(curr.substring(0, n))) {
                    hasOverlap = true;
                    break;
                }
            }
            if (hasOverlap) break;
        }
        assertTrue(hasOverlap, "应产生尾部重叠");
    }

    @Test
    void hardSplitsLongTextWithoutSeparators() {
        String text = "A".repeat(300);
        List<Chunk> chunks = splitter.split(text, new SplitOptions(60, 0, SplitOptions.DEFAULT_SEPARATORS, false));
        assertEquals(5, chunks.size());
        for (Chunk c : chunks) {
            assertEquals(60, c.length());
        }
    }

    @Test
    void handlesEmojiWithoutBreakingSurrogatePair() {
        String text = "😀".repeat(60);
        List<Chunk> chunks = splitter.split(text, new SplitOptions(21, 2, SplitOptions.DEFAULT_SEPARATORS, false));
        assertTrue(chunks.size() > 1);
        for (Chunk c : chunks) {
            assertTrue(c.length() <= 21);
            assertFalse(Character.isHighSurrogate(c.text().charAt(c.text().length() - 1))
                    || Character.isLowSurrogate(c.text().charAt(0)));
        }
    }

    @Test
    void rejectsInvalidOverlap() {
        assertThrows(IllegalArgumentException.class,
                () -> splitter.split("abc", new SplitOptions(10, 10, SplitOptions.DEFAULT_SEPARATORS, false)));
    }

    @Test
    void preservesParagraphBoundaryWhenPossible() {
        String text = "标题一\n内容说明内容说明。\n\n标题二\n另一段说明另一段说明。";
        List<Chunk> chunks = splitter.split(text, new SplitOptions(20, 0, SplitOptions.DEFAULT_SEPARATORS, true));
        assertTrue(chunks.size() >= 2);
        assertTrue(chunks.stream().allMatch(c -> c.length() <= 20));
    }
}
