package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.config.VllmProperties;
import com.rootbridge.zhixiang.aiservioce.security.DocAccessScope;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 对话模型与会话存储状态视图（GET /api/chat/info）：
 * 前端进入页面时展示模型名、是否就绪、记忆是否可用、当前角色可访问范围。
 */
@Service
public class ChatInfoService {

    private final VllmClient vllm;
    private final VllmProperties vllmProperties;
    private final RagProperties rag;
    private final ChatSessionService sessionService;

    public ChatInfoService(VllmClient vllm, VllmProperties vllmProperties, RagProperties rag,
                           ChatSessionService sessionService) {
        this.vllm = vllm;
        this.vllmProperties = vllmProperties;
        this.rag = rag;
        this.sessionService = sessionService;
    }

    public Map<String, Object> info(DocAccessScope roleScope) {
        VllmProperties.Chat cfg = vllmProperties.getChat();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("model", cfg.getModel());
        data.put("temperature", cfg.getTemperature());
        data.put("maxTokens", cfg.getMaxTokens());
        data.put("historyMaxMessages", cfg.getHistoryMaxMessages());
        data.put("ragTopK", rag.getTopK());
        // 当前所选角色的文档访问范围（最高可访问等级，兼容字段；完整集合由 DocAccessScope 管理）
        data.put("docClearance", clearanceName(roleScope));
        try {
            List<String> models = vllm.listChatModels();
            data.put("ready", models.contains(vllm.chatModel()));
            data.put("availableModels", models);
            data.put("error", models.contains(vllm.chatModel()) ? null : "对话模型 " + cfg.getModel() + " 未在 vLLM 服务中加载");
        } catch (VllmClient.VllmException e) {
            data.put("ready", false);
            data.put("availableModels", List.of());
            data.put("error", e.getMessage());
        }
        data.put("memory", sessionService.memoryStatus());
        return data;
    }

    private static String clearanceName(DocAccessScope scope) {
        if (scope == null || scope.isUnrestricted() || scope.isEmpty()) {
            return null;
        }
        var highest = scope.highest();
        return highest == null ? null : highest.name();
    }
}
