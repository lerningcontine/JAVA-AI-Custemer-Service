package com.rootbridge.zhixiang.aiservioce.model.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/** 对话请求体（POST /api/chat 与 /api/chat/stream 共用） */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ChatRequest {

    /** 问题文本（message 与 question 二选一，优先 message） */
    public String message;
    public String question;
    /** 客户端历史消息（服务端会话记忆优先，缺失时退回此字段） */
    public List<Map<String, Object>> history;
    public String typeId;
    public String category;
    /** 本次检索的密级上限（只能收窄角色可访问等级集合，不能扩大） */
    public String clearance;
    public Integer topK;
    public Boolean useRag;
    public Double temperature;
    public Integer maxTokens;
    @JsonAlias("conversation_id")
    public String conversationId;
}
