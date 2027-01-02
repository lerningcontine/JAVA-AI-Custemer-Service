package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.model.dto.ChatRequest;
import com.rootbridge.zhixiang.aiservioce.security.DocAccessScope;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 对话请求体 → 领域指令的转换：解析知识类型 / 会话 ID、归一历史消息，
 * 访问范围（角色等级集合 ∩ 请求 clearance）由 web 层解析后传入。
 */
@Component
public class ChatCommandFactory {

    private final KnowledgeCatalogService catalog;

    public ChatCommandFactory(KnowledgeCatalogService catalog) {
        this.catalog = catalog;
    }

    public ChatCommand from(ChatRequest body, DocAccessScope accessScope) {
        if (body == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String question = body.message;
        if (question == null || question.isBlank()) {
            question = body.question;
        }
        String typeId = trimToNull(body.typeId);
        String category = trimToNull(body.category);
        if (typeId != null) {
            typeId = catalog.requireType(typeId).id();
            category = null;
        }
        String conversationId = body.conversationId == null ? null : body.conversationId.trim();
        if (conversationId != null && (conversationId.isEmpty() || conversationId.length() > 40)) {
            conversationId = null;
        }
        List<java.util.Map<String, Object>> history = body.history == null ? List.of() : body.history;
        return new ChatCommand(question, history, typeId, category, accessScope, body.topK, body.useRag,
                body.temperature, body.maxTokens, conversationId);
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
