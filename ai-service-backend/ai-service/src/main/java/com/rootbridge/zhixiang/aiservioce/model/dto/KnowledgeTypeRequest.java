package com.rootbridge.zhixiang.aiservioce.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** 知识类型新建 / 编辑请求体（POST /api/knowledge/types、PUT /api/knowledge/types/{id}） */
@JsonIgnoreProperties(ignoreUnknown = true)
public class KnowledgeTypeRequest {

    public String name;
    public String description;
    /** 资料等级 L1 ~ L4；新建不传默认 L4，编辑不传表示不修改 */
    public String level;
}
