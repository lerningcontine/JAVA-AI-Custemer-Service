package com.rootbridge.zhixiang.aiservioce.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 智能客服会话记忆配置，对应 application-vllm.yaml 的 chat.memory.*。
 * 记忆存储：MySQL 为主存储（ai_chat_session / ai_chat_message），Redis 作为历史与列表缓存。
 */
@ConfigurationProperties(prefix = "chat.memory")
public class ChatMemoryProperties {

    /** 是否启用服务端会话持久化（关闭后问答仍可用，但记忆只由前端 history 携带） */
    private boolean enabled = true;
    /** 是否启用 Redis 缓存（关闭或 Redis 不可用时自动只走 MySQL） */
    private boolean redisEnabled = true;
    /** 会话列表最多返回条数（每用户） */
    private int sessionListLimit = 50;
    /** 会话详情最多返回最近消息条数 */
    private int sessionMessagesLimit = 200;
    /** 每个会话最多保留消息条数，超出后裁剪最旧消息 */
    private int maxMessagesPerSession = 200;
    /** Redis 缓存有效期（秒） */
    private long cacheTtlSeconds = 86400;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }
    public boolean isRedisEnabled() { return redisEnabled; }
    public void setRedisEnabled(boolean v) { redisEnabled = v; }
    public int getSessionListLimit() { return sessionListLimit; }
    public void setSessionListLimit(int v) { sessionListLimit = v; }
    public int getSessionMessagesLimit() { return sessionMessagesLimit; }
    public void setSessionMessagesLimit(int v) { sessionMessagesLimit = v; }
    public int getMaxMessagesPerSession() { return maxMessagesPerSession; }
    public void setMaxMessagesPerSession(int v) { maxMessagesPerSession = v; }
    public long getCacheTtlSeconds() { return cacheTtlSeconds; }
    public void setCacheTtlSeconds(long v) { cacheTtlSeconds = v; }
}
