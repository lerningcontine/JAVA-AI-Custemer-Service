package com.rootbridge.zhixiang.documenttool.extractor;

import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

/** PDF 提取：基于 PDFBox，按页提取文本并保留页间分隔，便于符号递归切块 */
@Component
public class PdfExtractor implements DocumentExtractor {

    @Override
    public Set<String> supportedExtensions() {
        return Set.of("pdf");
    }

    @Override
    public String backendName() {
        return "Apache PDFBox (PDF)";
    }

    @Override
    public ExtractResult extract(byte[] content, String fileName) {
        try (PDDocument doc = Loader.loadPDF(content)) {
            if (doc.isEncrypted()) {
                throw new ExtractionException("PDF 已加密，无法提取内容：" + fileName);
            }
            int pages = doc.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setLineSeparator("\n");
            stripper.setParagraphEnd("\n\n");
            stripper.setWordSeparator(" ");

            StringBuilder sb = new StringBuilder();
            int nonEmptyPages = 0;
            for (int page = 1; page <= pages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(doc);
                if (pageText != null && !pageText.isBlank()) {
                    if (nonEmptyPages > 0) {
                        sb.append("\n\n");
                    }
                    sb.append(pageText.trim());
                    nonEmptyPages++;
                }
            }
            String text = sb.toString();
            ExtractResult result = ExtractResult.of(text, backendName(), nonEmptyPages);
            if (text.length() < 20 && pages > 0) {
                result.withWarning("提取到的文本极少，可能为扫描件/图片型 PDF，需先进行 OCR 再切块");
            }
            if (pages > 200) {
                result.withWarning("PDF 共 " + pages + " 页，处理耗时可能较长");
            }
            return result;
        } catch (ExtractionException e) {
            throw e;
        } catch (Exception e) {
            throw new ExtractionException("PDF 解析失败：" + e.getMessage(), e);
        }
    }
}
