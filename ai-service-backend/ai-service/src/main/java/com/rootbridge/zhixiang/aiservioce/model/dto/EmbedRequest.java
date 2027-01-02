package com.rootbridge.zhixiang.aiservioce.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** 向量化调试请求体（POST /api/embed） */
@JsonIgnoreProperties(ignoreUnknown = true)
public class EmbedRequest {

    public List<String> texts;
}
