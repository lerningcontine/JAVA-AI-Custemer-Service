package com.rootbridge.zhixiang.documenttool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rootbridge.zhixiang.documenttool.extractor.DocExtractor;
import com.rootbridge.zhixiang.documenttool.extractor.DocxExtractor;
import com.rootbridge.zhixiang.documenttool.extractor.ExtractionException;
import com.rootbridge.zhixiang.documenttool.extractor.ExtractResult;
import com.rootbridge.zhixiang.documenttool.extractor.MarkdownExtractor;
import com.rootbridge.zhixiang.documenttool.extractor.PdfExtractor;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.junit.jupiter.api.Test;

class ExtractorTest {

    @Test
    void markdownExtractorKeepsStructure() {
        String md = "# 标题\n\n正文段落。\n\n| 列A | 列B |\n| --- | --- |\n| 1 | 2 |\n";
        ExtractResult result = new MarkdownExtractor().extract(md.getBytes(StandardCharsets.UTF_8), "a.md");
        assertTrue(result.getText().contains("# 标题"));
        assertTrue(result.getText().contains("| 列A | 列B |"));
        assertTrue(result.getBlockCount() > 4);
    }

    @Test
    void docxExtractorKeepsParagraphAndTableOrder() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFParagraph p = doc.createParagraph();
        p.createRun().setText("第一段正文内容");
        XWPFTable table = doc.createTable(2, 2);
        table.getRow(0).getCell(0).setText("姓名");
        table.getRow(0).getCell(1).setText("岗位");
        table.getRow(1).getCell(0).setText("张伟");
        table.getRow(1).getCell(1).setText("Java后端");
        XWPFParagraph p2 = doc.createParagraph();
        p2.createRun().setText("结尾段落");
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        doc.write(bos);
        doc.close();

        ExtractResult result = new DocxExtractor().extract(bos.toByteArray(), "sample.docx");
        String text = result.getText();
        assertTrue(text.contains("第一段正文内容"));
        assertTrue(text.contains("姓名 | 岗位"));
        assertTrue(text.contains("张伟 | Java后端"));
        assertTrue(text.contains("结尾段落"));
        assertTrue(text.indexOf("第一段正文内容") < text.indexOf("姓名 | 岗位"));
        assertTrue(text.indexOf("姓名 | 岗位") < text.indexOf("结尾段落"));
    }

    @Test
    void pdfExtractorReadsGeneratedPdf() throws Exception {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage();
        doc.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
            content.beginText();
            content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
            content.newLineAtOffset(72, 700);
            content.showText("Hello PDF content extraction");
            content.endText();
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        doc.save(bos);
        doc.close();

        ExtractResult result = new PdfExtractor().extract(bos.toByteArray(), "sample.pdf");
        assertTrue(result.getText().contains("Hello PDF content extraction"));
        assertTrue(result.getBlockCount() == 1);
    }

    @Test
    void docExtractorFallsBackForHtmlDisguisedAsDoc() {
        String html = "<html><body><p>伪装成doc的HTML内容</p><p>第二段</p></body></html>";
        ExtractResult result = new DocExtractor(new DocxExtractor())
                .extract(html.getBytes(StandardCharsets.UTF_8), "legacy.doc");
        assertTrue(result.getText().contains("伪装成doc的HTML内容"));
        assertFalse(result.getWarnings().isEmpty());
    }

    @Test
    void docxExtractorReadsTextInsideTextBoxes() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("正文标题");
        // 模拟 Word 文本框：AlternateContent 的 Choice（DrawingML 形状）与 Fallback（VML）各带一份相同文本
        String boxXml = "<w:p xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
                + " xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\""
                + " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " xmlns:wps=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\""
                + " xmlns:v=\"urn:schemas-microsoft-com:vml\">"
                + "<w:r><mc:AlternateContent>"
                + "<mc:Choice Requires=\"wps\"><w:drawing><wp:inline><a:graphic>"
                + "<a:graphicData uri=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\">"
                + "<wps:wsp><wps:txbx><w:txbxContent>"
                + "<w:p><w:r><w:t>文本框里的姓名</w:t></w:r></w:p>"
                + "<w:p><w:r><w:t>文本框里的岗位</w:t></w:r></w:p>"
                + "</w:txbxContent></wps:txbx></wps:wsp>"
                + "</a:graphicData></a:graphic></wp:inline></w:drawing></mc:Choice>"
                + "<mc:Fallback><w:pict><v:shape><v:textbox><w:txbxContent>"
                + "<w:p><w:r><w:t>文本框里的姓名</w:t></w:r></w:p>"
                + "<w:p><w:r><w:t>文本框里的岗位</w:t></w:r></w:p>"
                + "</w:txbxContent></v:textbox></v:shape></w:pict></mc:Fallback>"
                + "</mc:AlternateContent></w:r></w:p>";
        try (XmlCursor dst = doc.getDocument().getBody().newCursor();
             XmlCursor src = XmlObject.Factory.parse(boxXml).newCursor()) {
            dst.toEndToken();
            src.toFirstChild();
            src.copyXml(dst);
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        doc.write(bos);
        doc.close();

        ExtractResult result = new DocxExtractor().extract(bos.toByteArray(), "textbox.docx");
        String text = result.getText();
        assertTrue(text.contains("正文标题"));
        assertTrue(text.contains("文本框里的姓名"));
        assertTrue(text.contains("文本框里的岗位"));
        assertTrue(text.indexOf("正文标题") < text.indexOf("文本框里的姓名"));
        // Choice 与 Fallback 中重复的文本框内容应去重，只保留一份
        assertEquals(1, text.split("文本框里的姓名", -1).length - 1);
        assertEquals(1, text.split("文本框里的岗位", -1).length - 1);
        assertTrue(result.getWarnings().isEmpty());
    }

    @Test
    void rejectsInvalidDocxBytes() {
        assertThrows(ExtractionException.class,
                () -> new DocxExtractor().extract("not a zip".getBytes(StandardCharsets.UTF_8), "bad.docx"));
    }
}
