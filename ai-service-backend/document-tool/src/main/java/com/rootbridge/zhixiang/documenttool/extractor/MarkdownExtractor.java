package com.rootbridge.zhixiang.documenttool.extractor;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Markdown 纯文本提取：保留标题、列表、代码块与表格标记，便于符号切块识别段落 */
@Component
public class MarkdownExtractor implements DocumentExtractor {

    @Override
    public Set<String> supportedExtensions() {
        return Set.of("md", "markdown", "mdx", "txt");
    }

    @Override
    public String backendName() {
        return "UTF-8 Markdown 原生解析器";
    }

    @Override
    public ExtractResult extract(byte[] content, String fileName) {
        String text = new String(content, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        int blocks = text.lines().mapToInt(line -> line.isBlank() ? 0 : 1).sum();
        ExtractResult result = ExtractResult.of(text, backendName(), blocks);
        if (text.isBlank()) {
            result.withWarning("文件内容为空");
        }
        return result;
    }
}
