package com.rootbridge.zhixiang.documenttool.api.dto;

import java.util.List;
import lombok.Data;

/** 纯文本直接处理请求（用于调试提取模式与切块策略参数） */
@Data
public class TextSplitRequest {

    private String text;
    private String mode;
    private String strategy;
    private Integer chunkSize;
    private Integer chunkOverlap;
    private List<String> separators;
    private Boolean normalize;
    private Boolean includeFullText;
}
