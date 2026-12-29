package com.rootbridge.zhixiang.documenttool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rootbridge.zhixiang.documenttool.api.dto.ExtractResponse;
import com.rootbridge.zhixiang.documenttool.chunker.Chunk;
import com.rootbridge.zhixiang.documenttool.chunker.ChunkStrategy;
import com.rootbridge.zhixiang.documenttool.chunker.OverlapWindowSplitter;
import com.rootbridge.zhixiang.documenttool.chunker.RecursiveSymbolSplitter;
import com.rootbridge.zhixiang.documenttool.chunker.SplitOptions;
import com.rootbridge.zhixiang.documenttool.config.DocumentToolProperties;
import com.rootbridge.zhixiang.documenttool.extractor.DocExtractor;
import com.rootbridge.zhixiang.documenttool.extractor.DocxExtractor;
import com.rootbridge.zhixiang.documenttool.extractor.ExtractorRegistry;
import com.rootbridge.zhixiang.documenttool.extractor.MarkdownExtractor;
import com.rootbridge.zhixiang.documenttool.extractor.PdfExtractor;
import com.rootbridge.zhixiang.documenttool.service.DocumentProcessService;
import com.rootbridge.zhixiang.documenttool.service.ProcessMode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class ProcessModeAndStrategyTest {

    private final OverlapWindowSplitter overlapSplitter = new OverlapWindowSplitter();
    private final RecursiveSymbolSplitter recursiveSplitter = new RecursiveSymbolSplitter();

    private DocumentProcessService service() {
        DocxExtractor docx = new DocxExtractor();
        ExtractorRegistry registry = new ExtractorRegistry(List.of(
                new PdfExtractor(), docx, new DocExtractor(docx), new MarkdownExtractor()));
        return new DocumentProcessService(registry, recursiveSplitter, overlapSplitter,
                new DocumentToolProperties());
    }

    @Test
    void overlapWindowStrictlySharesOverlapAndUsesFixedStep() {
        String text = "0123456789ABCDEFGHIJ";
        List<Chunk> chunks = overlapSplitter.split(text, new SplitOptions(8, 3, List.of(), false));
        assertEquals(4, chunks.size());
        assertEquals("01234567", chunks.get(0).text());
        assertEquals("56789ABC", chunks.get(1).text());
        assertEquals("ABCDEFGH", chunks.get(2).text());
        assertEquals("FGHIJ", chunks.get(3).text());
        for (int i = 1; i < chunks.size(); i++) {
            String prev = chunks.get(i - 1).text();
            String curr = chunks.get(i).text();
            assertTrue(prev.endsWith(curr.substring(0, 3)), "相邻块须严格共享 3 个重叠字符");
            assertEquals(chunks.get(i).start(), chunks.get(i - 1).end() - 3);
        }
        for (Chunk c : chunks) {
            assertEquals(text.substring(c.start(), c.end()), c.text());
            assertTrue(c.length() <= 8);
        }
    }

    @Test
    void overlapWindowZeroOverlapAndUnicodeSafety() {
        String plain = "A".repeat(250);
        List<Chunk> zero = overlapSplitter.split(plain, new SplitOptions(60, 0, List.of(), false));
        assertEquals(5, zero.size());
        assertEquals(plain, String.join("", zero.stream().map(Chunk::text).toList()));

        String unicode = "合同😀签署完毕，保密义务持续有效😀；";
        String repeated = unicode.repeat(6);
        List<Chunk> safe = overlapSplitter.split(repeated, new SplitOptions(17, 4, List.of(), false));
        assertTrue(safe.size() > 1);
        for (Chunk c : safe) {
            assertEquals(repeated.substring(c.start(), c.end()), c.text());
            assertFalse(Character.isHighSurrogate(c.text().charAt(c.text().length() - 1)), "不得截断代理对");
            assertFalse(Character.isLowSurrogate(c.text().charAt(0)), "不得截断代理对");
        }
    }

    @Test
    void extractOnlyReturnsFullTextWithoutChunks() {
        String md = "# 制度标题\n\n第一条 员工应遵守考勤制度。\n第二条 请假需提前提交申请。\n";
        MockMultipartFile file = new MockMultipartFile("file", "policy.md", "text/markdown",
                md.getBytes(StandardCharsets.UTF_8));
        ExtractResponse res = service().processFile(file, "extract_only", "recursive_symbol",
                80, 10, null, true, false);
        assertEquals("extract_only", res.getMode());
        assertNull(res.getStrategy());
        assertEquals(0, res.getChunkCount());
        assertTrue(res.getChunks().isEmpty());
        assertNotNull(res.getFullText());
        assertTrue(res.getFullText().contains("第一条 员工应遵守考勤制度。"));
    }

    @Test
    void bothChunkStrategiesWorkThroughService() {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 8; i++) {
            sb.append("第").append(i).append("条：员工应当遵守公司各项规章制度，按要求完成岗位职责；")
              .append("如遇特殊情况需及时向上级主管报告，并按流程办理审批手续。\n\n");
        }
        String md = sb.toString();
        DocumentProcessService svc = service();

        MockMultipartFile f1 = new MockMultipartFile("file", "a.md", "text/markdown", md.getBytes(StandardCharsets.UTF_8));
        ExtractResponse recursive = svc.processFile(f1, "extract_and_chunk", "recursive_symbol",
                80, 15, null, true, false);
        assertEquals("extract_and_chunk", recursive.getMode());
        assertEquals("recursive_symbol", recursive.getStrategy());
        assertTrue(recursive.getChunkCount() > 3);
        assertTrue(recursive.getChunks().stream().allMatch(c -> c.getLength() <= 80));

        MockMultipartFile f2 = new MockMultipartFile("file", "a.md", "text/markdown", md.getBytes(StandardCharsets.UTF_8));
        ExtractResponse overlap = svc.processFile(f2, "extract_and_chunk", "overlap_window",
                80, 15, null, true, false);
        assertEquals("overlap_window", overlap.getStrategy());
        assertTrue(overlap.getChunkCount() > 3);
        assertTrue(overlap.getChunks().stream().allMatch(c -> c.getLength() <= 80));
        for (int i = 1; i < overlap.getChunks().size(); i++) {
            String prev = overlap.getChunks().get(i - 1).getText();
            String curr = overlap.getChunks().get(i).getText();
            assertTrue(prev.endsWith(curr.substring(0, 15)), "滑动窗口策略相邻块应严格重叠 15 字");
        }
    }

    @Test
    void rejectUnknownModeOrStrategy() {
        assertEquals(ProcessMode.EXTRACT_ONLY, ProcessMode.from("EXTRACT_ONLY"));
        assertEquals(ChunkStrategy.OVERLAP_WINDOW, ChunkStrategy.from("overlap_window"));
        assertThrows(IllegalArgumentException.class, () -> ProcessMode.from("unknown_mode"));
        assertThrows(IllegalArgumentException.class, () -> ChunkStrategy.from("unknown_strategy"));
    }
}
