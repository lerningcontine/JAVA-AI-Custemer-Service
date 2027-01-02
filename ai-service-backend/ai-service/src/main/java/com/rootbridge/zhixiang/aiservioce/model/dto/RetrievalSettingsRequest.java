package com.rootbridge.zhixiang.aiservioce.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** 检索阈值设置请求体（PUT /api/knowledge/retrieval-settings） */
@JsonIgnoreProperties(ignoreUnknown = true)
public class RetrievalSettingsRequest {

    public Double scoreThreshold;
}
