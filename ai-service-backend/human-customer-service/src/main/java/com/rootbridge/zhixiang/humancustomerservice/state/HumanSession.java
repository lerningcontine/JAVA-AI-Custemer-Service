package com.rootbridge.zhixiang.humancustomerservice.state;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 人工客服会话状态（保存在 Redis human:chat:session:{id}）。
 * 仅 WAITING / ACTIVE 的进行中会话存在于 Redis；关闭后从 Redis 移除，以 MySQL human_chat_session 为准。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class HumanSession {

    public String id;
    public Long userId;
    public String userName;
    public String question;
    public String aiConversationId;
    public long createdAt;

    public Long agentId;
    public String agentName;
    public String status;
    public String lastMessage;
    public int messageCount;
    public String endedBy;
    public Long acceptedAt;
    public Long closedAt;
    public long updatedAt;

    public HumanSession() {
    }

    public HumanSession(String id, Long userId, String userName, String question, String aiConversationId, long createdAt) {
        this.id = id;
        this.userId = userId;
        this.userName = userName;
        this.question = question;
        this.aiConversationId = aiConversationId;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
        this.status = "WAITING";
    }
}
