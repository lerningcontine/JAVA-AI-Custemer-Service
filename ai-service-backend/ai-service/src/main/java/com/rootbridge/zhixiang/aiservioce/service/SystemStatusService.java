package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.repository.VectorStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务状态与配置视图：健康检查（/api/health）与前端下拉配置（/api/config）。
 */
@Service
public class SystemStatusService {

    private final EmbeddingService embedding;
    private final VllmClient vllm;
    private final VectorStore store;
    private final RagProperties rag;
    private final KnowledgeCatalogService catalog;
    private final RetrievalSettings retrievalSettings;

    public SystemStatusService(EmbeddingService embedding, VllmClient vllm, VectorStore store, RagProperties rag,
                               KnowledgeCatalogService catalog, RetrievalSettings retrievalSettings) {
        this.embedding = embedding;
        this.vllm = vllm;
        this.store = store;
        this.rag = rag;
        this.catalog = catalog;
        this.retrievalSettings = retrievalSettings;
    }

    /** 健康检查：向量库、向量化探针、对话模型探针 */
    public Map<String, Object> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "UP");
        m.put("service", "ai-service");
        m.put("vectorStore", store.backend());
        m.put("model", embedding.model());
        m.put("dimension", embedding.dimension());
        m.put("storeSize", store.size());
        m.put("typeCount", catalog.listTypes().size());
        try {
            EmbeddingService.EmbedResult probe = embedding.embed(List.of("连通性自检"));
            m.put("embedProbe", probe.vectors().get(0).length == 1024 ? "OK" : "DIM_MISMATCH");
            m.put("embedLatencyMs", probe.elapsedMs());
        } catch (Exception e) {
            m.put("embedProbe", "FAIL: " + e.getMessage());
        }
        m.put("chatModel", vllm.chatModel());
        try {
            List<String> models = vllm.listChatModels();
            m.put("chatAvailableModels", models);
            m.put("chatProbe", models.contains(vllm.chatModel()) ? "OK" : "MODEL_MISSING");
        } catch (Exception e) {
            m.put("chatProbe", "FAIL: " + e.getMessage());
        }
        return m;
    }

    /** 供前端下拉使用的配置：可选知识类型（含统计）与检索参数 */
    public Map<String, Object> config() {
        List<Map<String, Object>> types = catalog.typeViews();
        List<String> categories = new ArrayList<>();
        for (Map<String, Object> t : types) {
            categories.add(String.valueOf(t.get("name")));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("model", embedding.model());
        m.put("dimension", embedding.dimension());
        m.put("vectorStore", store.backend());
        m.put("categories", categories);
        m.put("types", types);
        m.put("levels", levelViews());
        m.put("defaultLevel", DataLevel.DEFAULT.name());
        m.put("batchSize", rag.getBatchSize());
        m.put("topK", rag.getTopK());
        m.put("scoreThreshold", retrievalSettings.getScoreThreshold());
        m.put("defaultScoreThreshold", retrievalSettings.getDefaultThreshold());
        m.put("maxInputTokens", rag.getMaxInputTokens());
        return m;
    }

    /** 资料密级选项：L1 最高（绝密）→ L4 最低（公开），rank 越小越机密 */
    private static List<Map<String, Object>> levelViews() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (DataLevel l : DataLevel.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", l.name());
            m.put("label", l.label());
            m.put("rank", l.rank());
            list.add(m);
        }
        return list;
    }
}
