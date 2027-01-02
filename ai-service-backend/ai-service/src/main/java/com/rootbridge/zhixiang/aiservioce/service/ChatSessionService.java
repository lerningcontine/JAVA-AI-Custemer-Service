package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.config.VllmProperties;
import com.rootbridge.zhixiang.aiservioce.repository.ChatMemoryRepository;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 对话会话服务：会话列表 / 新建 / 详情 / 重命名 / 删除 / 清空，以及服务端会话历史与落库。
 * 会话持久化细节（MySQL + Redis 缓存与降级）由 {@link ChatMemoryRepository} 承担。
 */
@Service
public class ChatSessionService {

    private final ChatMemoryRepository repository;
    private final VllmProperties vllmProperties;

    public ChatSessionService(ChatMemoryRepository repository, VllmProperties vllmProperties) {
        this.repository = repository;
        this.vllmProperties = vllmProperties;
    }

    /** 当前用户的会话列表（有消息的会话，按最近更新倒序） */
    public Map<String, Object> listSessions(String userId) {
        List<Map<String, Object>> list = repository.listSessions(userId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessions", list);
        data.put("total", list.size());
        return data;
    }

    /** 新建空会话（服务端生成 conversationId） */
    public Map<String, Object> createSession(String userId, String title) {
        return repository.createSession(userId, title);
    }

    /** 会话详情：会话元信息 + 最近消息（含参考知识元信息） */
    public Map<String, Object> getSession(String conversationId, String userId) {
        Map<String, Object> session = repository.getSession(conversationId, userId);
        if (session == null) {
            throw new IllegalArgumentException("会话不存在或已删除");
        }
        return session;
    }

    /** 重命名会话（1~100 字） */
    public Map<String, Object> renameSession(String conversationId, String userId, String title) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("会话标题不能为空");
        }
        String t = title.trim();
        if (t.length() > 100) {
            throw new IllegalArgumentException("会话标题过长，请控制在 100 字以内");
        }
        boolean ok = repository.renameSession(conversationId, userId, t);
        if (!ok) {
            throw new IllegalArgumentException("会话不存在或已删除");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", conversationId);
        data.put("title", t);
        return data;
    }

    /** 删除会话及其消息 */
    public Map<String, Object> deleteSession(String conversationId, String userId) {
        boolean ok = repository.deleteSession(conversationId, userId);
        if (!ok) {
            throw new IllegalArgumentException("会话不存在或已删除");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", conversationId);
        data.put("deleted", true);
        return data;
    }

    /** 清空会话消息（保留会话与标题） */
    public Map<String, Object> clearSession(String conversationId, String userId) {
        boolean ok = repository.clearSession(conversationId, userId);
        if (!ok) {
            throw new IllegalArgumentException("会话不存在或已删除");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", conversationId);
        data.put("cleared", true);
        return data;
    }

    /**
     * 服务端会话记忆优先：带 conversationId 且属于当前用户时取服务端最近历史；
     * 否则（新会话 / 会话不存在 / 属于他人 / 存储不可用）退回请求体 history，保证降级时仍有记忆。
     */
    public List<Map<String, Object>> effectiveHistory(String conversationId,
                                                      List<Map<String, Object>> requestHistory,
                                                      String userId) {
        int max = Math.max(0, vllmProperties.getChat().getHistoryMaxMessages());
        if (max > 0 && conversationId != null) {
            List<Map<String, Object>> server = repository.loadHistory(conversationId, userId, max);
            if (!server.isEmpty()) {
                return server;
            }
        }
        return requestHistory == null ? List.of() : requestHistory;
    }

    /** 保存一轮问答（降级时 persisted=false，不阻断对话） */
    public ChatMemoryRepository.SavedTurn saveTurn(String conversationId, String userId, String question, String reply,
                                                   String model, String clearance, Integer latencyMs,
                                                   List<Map<String, Object>> references) {
        return repository.saveTurn(conversationId, userId, question, reply, model, clearance, latencyMs, references);
    }

    /** 会话存储状态（供 /api/chat/info 展示） */
    public Map<String, Object> memoryStatus() {
        return repository.status();
    }
}
