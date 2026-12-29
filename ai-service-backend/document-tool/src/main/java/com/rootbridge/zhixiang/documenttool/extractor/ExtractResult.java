package com.rootbridge.zhixiang.documenttool.extractor;

import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;

/** 提取器统一输出：纯文本 + 解析后端 + 块（段落/表格/页）统计 + 告警 */
@Data
@AllArgsConstructor
public class ExtractResult {

    private String text;
    private String extractor;
    private int blockCount;
    private List<String> warnings;

    public static ExtractResult of(String text, String extractor, int blockCount) {
        return new ExtractResult(text == null ? "" : text, extractor, blockCount, new ArrayList<>());
    }

    public ExtractResult withWarning(String warning) {
        this.warnings.add(warning);
        return this;
    }
}
