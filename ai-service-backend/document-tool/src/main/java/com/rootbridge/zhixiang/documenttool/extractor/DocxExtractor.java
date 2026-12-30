package com.rootbridge.zhixiang.documenttool.extractor;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.xml.namespace.QName;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.xmlbeans.XmlCursor;
import org.springframework.stereotype.Component;

/**
 * DOCX 提取：
 * 1) 按正文元素顺序输出段落与表格，避免正文与表格顺序错乱；
 * 2) 额外提取「文本框 / 形状」中的文字（w:txbxContent）。
 *
 * <p>很多模板化 Word 文档（如简历、海报式排版）把全部文字放在文本框/形状里，
 * POI 的 {@code XWPFParagraph#getText()} 只读取段落直属的 run，不会进入
 * {@code w:drawing}/{@code w:pict} 内的 {@code w:txbxContent}，导致提取结果为 0 字。
 * 这里通过 XmlCursor 遍历 document.xml，按段落收集所有文本框文字；
 * 同一内容常因 AlternateContent（Choice + Fallback）重复出现，故按文本去重。</p>
 */
@Component
public class DocxExtractor implements DocumentExtractor {

    @Override
    public Set<String> supportedExtensions() {
        return Set.of("docx");
    }

    @Override
    public String backendName() {
        return "Apache POI XWPF (DOCX)";
    }

    @Override
    public ExtractResult extract(byte[] content, String fileName) {
        if (FileMagic.valueOf(content) != FileMagic.OOXML) {
            throw new ExtractionException("文件不是有效的 DOCX（OOXML）格式：" + fileName);
        }
        List<String> blocks = new ArrayList<>();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(content))) {
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String text = paragraph.getText();
                    if (text != null && !text.isBlank()) {
                        blocks.add(text.trim());
                    }
                } else if (element instanceof XWPFTable table) {
                    List<String> rows = new ArrayList<>();
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            cells.add(cell.getText().replaceAll("\\s+", " ").trim());
                        }
                        rows.add(String.join(" | ", cells));
                    }
                    if (!rows.isEmpty()) {
                        blocks.add(String.join("\n", rows));
                    }
                }
            }
            // 补充提取文本框 / 形状中的文字，去重后追加到正文块之后
            Set<String> known = new HashSet<>(blocks);
            Set<String> added = new HashSet<>();
            for (String boxText : extractTextBoxBlocks(doc)) {
                if (known.contains(boxText) || !added.add(boxText)) {
                    continue;
                }
                blocks.add(boxText);
            }
        } catch (ExtractionException e) {
            throw e;
        } catch (Exception e) {
            throw new ExtractionException("DOCX 解析失败：" + e.getMessage(), e);
        }
        ExtractResult result = ExtractResult.of(String.join("\n\n", blocks), backendName(), blocks.size());
        if (blocks.isEmpty()) {
            result.withWarning("未提取到正文文本，文档可能仅包含图片或嵌入对象");
        }
        return result;
    }

    /**
     * 遍历 document.xml，收集每个 {@code w:txbxContent}（文本框/形状）内的段落文字。
     * 按 XML 出现顺序返回非空文本块（未去重，由调用方去重）。
     *
     * <p>注意：XmlCursor 在 END 令牌上 {@code getName()} 返回 null，需用标签栈配对开始/结束元素。</p>
     */
    List<String> extractTextBoxBlocks(XWPFDocument doc) {
        List<String> boxes = new ArrayList<>();
        XmlCursor cursor = doc.getDocument().newCursor();
        try {
            java.util.Deque<String> stack = new java.util.ArrayDeque<>();
            int depth = 0;
            StringBuilder paragraph = new StringBuilder();
            StringBuilder block = new StringBuilder();
            XmlCursor.TokenType token;
            while (!(token = cursor.toNextToken()).isNone()) {
                if (token.isStart()) {
                    String local = localName(cursor.getName());
                    stack.push(local);
                    if ("txbxContent".equals(local)) {
                        depth++;
                        if (depth == 1) {
                            paragraph.setLength(0);
                            block.setLength(0);
                        }
                    } else if (depth > 0) {
                        if ("t".equals(local)) {
                            String value = cursor.getTextValue();
                            if (value != null && !value.isEmpty()) {
                                paragraph.append(value);
                            }
                        } else if ("tab".equals(local)) {
                            paragraph.append('\t');
                        } else if ("br".equals(local) || "cr".equals(local)) {
                            paragraph.append('\n');
                        }
                    }
                } else if (token.isEnd()) {
                    String local = stack.isEmpty() ? "" : stack.pop();
                    if (depth > 0) {
                        if ("txbxContent".equals(local)) {
                            flushParagraph(block, paragraph);
                            depth--;
                            if (depth == 0) {
                                String text = block.toString().trim();
                                if (!text.isEmpty()) {
                                    boxes.add(text);
                                }
                            }
                        } else if ("p".equals(local)) {
                            flushParagraph(block, paragraph);
                        }
                    }
                }
            }
        } finally {
            cursor.dispose();
        }
        return boxes;
    }

    private static String localName(QName name) {
        return name == null ? "" : name.getLocalPart();
    }

    private static void flushParagraph(StringBuilder block, StringBuilder paragraph) {
        // 文本框排版常用「制表符/多空格」做两端对齐，这里收敛为单个空格，避免出现 年\t 龄：  22岁 这类噪声
        String text = paragraph.toString().replace('\t', ' ').replaceAll(" {2,}", " ").trim();
        if (!text.isEmpty()) {
            if (block.length() > 0) {
                block.append('\n');
            }
            block.append(text);
        }
        paragraph.setLength(0);
    }
}
