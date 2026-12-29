package com.rootbridge.zhixiang.documenttool.extractor;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.springframework.stereotype.Component;

/**
 * 旧版二进制 .doc 提取：
 * - OLE2 (D0 CF 11 E0) -> Apache POI HWPF；
 * - 若实为 DOCX/HTML/纯文本伪装成 .doc，则自动回退到对应解析路径并记录告警。
 */
@Component
public class DocExtractor implements DocumentExtractor {

    private final DocxExtractor docxExtractor;

    public DocExtractor(DocxExtractor docxExtractor) {
        this.docxExtractor = docxExtractor;
    }

    @Override
    public Set<String> supportedExtensions() {
        return Set.of("doc");
    }

    @Override
    public String backendName() {
        return "Apache POI HWPF (DOC)";
    }

    @Override
    public ExtractResult extract(byte[] content, String fileName) {
        if (content.length == 0) {
            throw new ExtractionException("文件内容为空：" + fileName);
        }
        FileMagic magic = FileMagic.valueOf(content);
        if (magic == FileMagic.OOXML) {
            ExtractResult result = docxExtractor.extract(content, fileName);
            result.setExtractor("Apache POI XWPF (DOC 实为 OOXML)");
            result.withWarning("文件扩展名为 .doc，实际是 DOCX 格式，已自动按 DOCX 解析");
            return result;
        }
        if (magic != FileMagic.OLE2) {
            return extractTextLikeDoc(content, fileName);
        }
        try (HWPFDocument doc = new HWPFDocument(new ByteArrayInputStream(content));
             WordExtractor extractor = new WordExtractor(doc)) {
            String text = extractor.getText().replace("\r\n", "\n").replace('\r', '\n');
            int blocks = text.lines().mapToInt(l -> l.isBlank() ? 0 : 1).sum();
            ExtractResult result = ExtractResult.of(text, backendName(), blocks);
            if (text.isBlank()) {
                result.withWarning("未提取到正文文本，文档可能受保护或仅包含图片");
            }
            return result;
        } catch (Exception e) {
            throw new ExtractionException("DOC 解析失败：" + e.getMessage(), e);
        }
    }

    private ExtractResult extractTextLikeDoc(byte[] content, String fileName) {
        String text = new String(content, StandardCharsets.UTF_8);
        String lower = text.substring(0, Math.min(text.length(), 500)).toLowerCase();
        String backend = "纯文本回退 (DOC)";
        if (lower.contains("<html") || lower.contains("<body") || lower.contains("<w:worddocument")) {
            text = text.replaceAll("(?is)<(script|style).*?</\\1>", " ")
                       .replaceAll("(?s)<[^>]+>", "\n")
                       .replace("&nbsp;", " ")
                       .replace("&amp;", "&")
                       .replace("&lt;", "<")
                       .replace("&gt;", ">");
            backend = "HTML 标签清洗回退 (DOC)";
        } else if (lower.startsWith("{\\rtf")) {
            text = text.replaceAll("\\\\par\\b", "\n")
                       .replaceAll("\\\\[a-z]+-?\\d* ?", "")
                       .replaceAll("[{}]", "");
            backend = "RTF 控制符清洗回退 (DOC)";
        }
        int blocks = text.lines().mapToInt(l -> l.isBlank() ? 0 : 1).sum();
        return ExtractResult.of(text, backend, blocks)
                .withWarning("文件扩展名为 .doc，但内容非 OLE2 二进制格式，已按 " + backend + " 回退提取：" + fileName);
    }
}
