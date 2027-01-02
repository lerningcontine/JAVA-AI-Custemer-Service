package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeChunk;
import com.rootbridge.zhixiang.aiservioce.model.dto.KnowledgeSearchRequest;
import com.rootbridge.zhixiang.aiservioce.repository.VectorStore;
import com.rootbridge.zhixiang.aiservioce.security.DocAccessScope;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端检索测试服务（POST /api/knowledge/search）：
 * 问题向量化 → COSINE 候选 → 可选重排 → 按阈值过滤；可按知识类型与资料等级过滤。
 * 未传 clearance 表示不按等级过滤（管理端检索测试不受角色等级集合限制）。
 */
@Service
public class KnowledgeSearchService {

    private final RetrievalService retrieval;
    private final RetrievalSettings retrievalSettings;
    private final RagProperties rag;
    private final KnowledgeCatalogService catalog;

    public KnowledgeSearchService(RetrievalService retrieval, RetrievalSettings retrievalSettings,
                                  RagProperties rag, KnowledgeCatalogService catalog) {
        this.retrieval = retrieval;
        this.retrievalSettings = retrievalSettings;
        this.rag = rag;
        this.catalog = catalog;
    }

    public Map<String, Object> search(KnowledgeSearchRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String question = req.question;
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question 不能为空");
        }
        String typeId = req.typeId;
        String category = req.category;
        if (typeId != null && !typeId.isBlank()) {
            typeId = catalog.requireType(typeId.trim()).id();
            category = null;  // 指定类型 ID 时以 ID 为准
        }
        // 管理端检索测试：未传 clearance 表示不按等级过滤；
        // 传入 clearance 时按层级语义展开为可访问等级集合（如 L2 → L2/L3/L4，不可访问 L1）
        DataLevel clearance = DataLevel.parseNullable(req.clearance);
        DocAccessScope accessScope = clearance == null ? DocAccessScope.unrestricted()
                : DocAccessScope.ofClearance(clearance);
        int topK = req.topK == null ? rag.getTopK() : req.topK;
        boolean rerank = !Boolean.FALSE.equals(req.rerank);
        // 阈值：默认用「RAG 知识管理」保存的全局阈值；检索测试可传 scoreThreshold 临时覆盖（不落盘）
        Double thresholdOverride = req.scoreThreshold;
        double effectiveThreshold = retrieval.resolveThreshold(thresholdOverride);

        List<VectorStore.Hit> hits = retrieval.search(question, typeId, category, accessScope, topK, rerank,
                thresholdOverride);

        List<Map<String, Object>> results = new ArrayList<>();
        for (VectorStore.Hit h : hits) {
            KnowledgeChunk c = h.chunk();
            if (c.content() == null || c.content().isBlank()) {
                continue;
            }
            Map<String, Object> m = c.metadata();
            m.put("content", c.content());
            m.put("score", h.score());
            results.add(m);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("question", question);
        data.put("typeId", typeId);
        data.put("category", category);
        data.put("clearance", clearance == null ? null : clearance.name());
        data.put("topK", topK);
        data.put("rerank", rerank);
        data.put("scoreThreshold", effectiveThreshold);
        data.put("results", results);
        data.put("fallback", results.isEmpty() ? "未检索到满足阈值（" + effectiveThreshold + "）的资料片段" : "");
        return data;
    }
}
