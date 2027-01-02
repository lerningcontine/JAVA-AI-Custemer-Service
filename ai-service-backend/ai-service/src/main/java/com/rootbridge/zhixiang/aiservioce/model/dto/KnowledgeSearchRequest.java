package com.rootbridge.zhixiang.aiservioce.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** 知识检索测试请求体（POST /api/knowledge/search） */
@JsonIgnoreProperties(ignoreUnknown = true)
public class KnowledgeSearchRequest {

    public String question;
    public String typeId;
    public String category;
    /** 管理端检索测试用：不传表示不按等级过滤；传入时按层级展开 */
    public String clearance;
    public Integer topK;
    public Boolean rerank;
    /** 本次检索临时覆盖的阈值（不落盘） */
    public Double scoreThreshold;
}
