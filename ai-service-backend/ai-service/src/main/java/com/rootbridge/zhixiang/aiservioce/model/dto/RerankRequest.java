package com.rootbridge.zhixiang.aiservioce.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** 重排调试请求体（POST /api/rerank） */
@JsonIgnoreProperties(ignoreUnknown = true)
public class RerankRequest {

    public String query;
    public List<String> documents;
}
