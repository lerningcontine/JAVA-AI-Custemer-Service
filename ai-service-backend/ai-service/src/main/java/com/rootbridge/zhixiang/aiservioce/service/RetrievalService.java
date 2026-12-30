package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.vector.DataLevel;
import com.rootbridge.zhixiang.aiservioce.vector.VectorStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 知识库检索收口：问题向量化 → Milvus COSINE 召回 → 可选 bge-m3 重排 → 按密级/阈值过滤。
 * 同时被「RAG 知识管理-检索测试」与「AI 智能客服」复用，保证两条链路检索语义一致。
 * 阈值取自 {@link RetrievalSettings}（RAG 知识管理可调并持久化），对重排与未重排结果统一生效。
 */
@Service
public class RetrievalService {

    private final EmbeddingService embedding;
    private final VllmClient vllm;
    private final VectorStore store;
    private final RagProperties rag;
    private final RetrievalSettings settings;

    public RetrievalService(EmbeddingService embedding, VllmClient vllm, VectorStore store,
                            RagProperties rag, RetrievalSettings settings) {
        this.embedding = embedding;
        this.vllm = vllm;
        this.store = store;
        this.rag = rag;
        this.settings = settings;
    }

    /**
     * 使用全局阈值检索。
     *
     * @param question  用户问题
     * @param typeId    限定知识类型 ID（可空）
     * @param category  限定知识类型名称（可空；typeId 指定时忽略）
     * @param clearance 可访问密级（可空表示不过滤）
     * @param topK      最终返回条数
     * @param rerank    是否使用 bge-m3 重排
     */
    public List<VectorStore.Hit> search(String question, String typeId, String category,
                                        DataLevel clearance, int topK, boolean rerank) {
        return search(question, typeId, category, clearance, topK, rerank, null);
    }

    /**
     * @param thresholdOverride 本次检索临时覆盖的阈值（0~1，仅检索测试用），为空时用全局阈值
     */
    public List<VectorStore.Hit> search(String question, String typeId, String category,
                                        DataLevel clearance, int topK, boolean rerank,
                                        Double thresholdOverride) {
        double threshold = settings.resolve(thresholdOverride);
        float[] qv = embedding.embed(List.of(question)).vectors().get(0);
        List<VectorStore.Hit> hits = store.search(qv, Math.max(topK, rag.getCandidateLimit()), typeId, category, clearance);
        if (hits.isEmpty()) {
            return new ArrayList<>();
        }

        List<VectorStore.Hit> ranked;
        if (rerank) {
            List<String> docs = new ArrayList<>();
            for (VectorStore.Hit h : hits) {
                docs.add(h.chunk().content());
            }
            List<Double> scores = vllm.rerank(question, docs);
            List<Merged> merged = new ArrayList<>();
            for (int i = 0; i < hits.size(); i++) {
                double score = i < scores.size() && scores.get(i) != null ? scores.get(i) : 0d;
                merged.add(new Merged(hits.get(i), score));
            }
            merged.sort(Comparator.comparingDouble((Merged m) -> m.score()).reversed());
            ranked = new ArrayList<>();
            for (Merged m : merged) {
                ranked.add(new VectorStore.Hit(m.hit().chunk(), m.score()));
            }
        } else {
            ranked = new ArrayList<>(hits);
            ranked.sort(Comparator.comparingDouble(VectorStore.Hit::score).reversed());
        }

        // 先按阈值过滤再去重取 topK：避免低分项占位导致满足阈值的结果被截掉
        List<VectorStore.Hit> results = new ArrayList<>();
        for (VectorStore.Hit h : ranked) {
            if (results.size() >= topK) {
                break;
            }
            if (h.score() < threshold) {
                continue;
            }
            String content = h.chunk().content();
            if (content == null || content.isBlank()) {
                continue;
            }
            results.add(h);
        }
        return results;
    }

    /** 本次检索实际生效的阈值（override 为空取全局设置，非法值抛 400） */
    public double resolveThreshold(Double override) {
        return settings.resolve(override);
    }

    private record Merged(VectorStore.Hit hit, double score) {}
}
