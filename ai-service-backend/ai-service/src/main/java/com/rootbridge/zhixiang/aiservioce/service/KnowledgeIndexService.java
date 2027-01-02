package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeChunk;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeType;
import com.rootbridge.zhixiang.aiservioce.model.dto.KnowledgeIndexRequest;
import com.rootbridge.zhixiang.aiservioce.repository.VectorStore;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识入库与切块管理服务：切块校验 → 向量化 → 写入向量库；以及切块列表、删除与向量化/重排调试。
 * 资料等级继承所属知识类型的等级，不在文档级单独设置。
 */
@Service
public class KnowledgeIndexService {

    private final EmbeddingService embedding;
    private final VllmClient vllm;
    private final VectorStore store;
    private final KnowledgeCatalogService catalog;

    public KnowledgeIndexService(EmbeddingService embedding, VllmClient vllm, VectorStore store,
                                 KnowledgeCatalogService catalog) {
        this.embedding = embedding;
        this.vllm = vllm;
        this.store = store;
        this.catalog = catalog;
    }

    /**
     * 内容入库（直接插入的整块，或切块结果均可）。
     * typeId 优先；只传 category（类型名称）时按名称匹配，不存在则自动创建类型。
     * 每个切块都会带上 typeId / category（类型名）与 remark 两个业务元信息，以及来源/偏移/策略/模型等溯源信息。
     */
    public Map<String, Object> index(KnowledgeIndexRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        KnowledgeType type = resolveType(req);
        String remark = req.remark;
        if (remark != null && remark.length() > 500) {
            throw new IllegalArgumentException("备注不能超过 500 字");
        }
        // 资料等级继承所属知识类型的等级（L1 绝密 ~ L4 公开），不在文档级单独设置
        DataLevel level = type.level();
        String title = req.title;
        if (title == null || title.isBlank()) {
            title = "未命名文档";
        }
        List<KnowledgeIndexRequest.Chunk> chunks = req.chunks;
        if (chunks == null || chunks.isEmpty()) {
            throw new IllegalArgumentException("chunks 不能为空，请先提取内容或切块");
        }
        String archiveId = req.archiveId;
        if (archiveId == null || archiveId.isBlank()) {
            archiveId = stableArchiveId(title, type.id());
        }

        // 跳过空文本切块，避免零向量污染检索结果
        List<KnowledgeIndexRequest.Chunk> validChunks = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            KnowledgeIndexRequest.Chunk c = chunks.get(i);
            String t = c == null ? null : c.text;
            if (t == null || t.isBlank()) {
                warnings.add("第 " + i + " 块内容为空，已跳过不入库");
                continue;
            }
            validChunks.add(c);
            texts.add(t);
        }
        if (validChunks.isEmpty()) {
            throw new IllegalArgumentException("所有切块内容均为空，无法入库");
        }
        EmbeddingService.EmbedResult embedded = embedding.embed(texts);
        warnings.addAll(embedded.warnings());

        boolean replace = req.replace == null || req.replace;
        int replaced = replace ? store.deleteByArchiveId(archiveId) : 0;
        long now = System.currentTimeMillis();

        List<KnowledgeChunk> records = new ArrayList<>();
        List<Map<String, Object>> metaList = new ArrayList<>();
        for (int i = 0; i < validChunks.size(); i++) {
            KnowledgeIndexRequest.Chunk c = validChunks.get(i);
            int idx = c.index == null ? i : c.index;
            String chunkId = archiveId + ":" + idx;
            KnowledgeChunk kc = new KnowledgeChunk(
                    chunkId, archiveId, title, type.id(), type.name(), level.name(), remark == null ? "" : remark,
                    req.fileType, idx, c.start, c.end, c.length, texts.get(i), embedded.vectors().get(i),
                    req.strategy, req.chunkSize, req.chunkOverlap, embedded.model(), embedded.dimension(), now);
            records.add(kc);
            metaList.add(kc.metadata());
        }
        store.upsert(records);  // chunkId 幂等：同一文档重复入库只覆盖不堆积

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("archiveId", archiveId);
        data.put("title", title);
        data.put("typeId", type.id());
        data.put("category", type.name());
        data.put("level", level.name());
        data.put("levelLabel", level.label());
        data.put("remark", remark == null ? "" : remark);
        data.put("strategy", req.strategy);
        data.put("indexed", records.size());
        data.put("skipped", chunks.size() - records.size());
        data.put("replaced", replaced);
        data.put("model", embedded.model());
        data.put("dimension", embedded.dimension());
        data.put("elapsedMs", embedded.elapsedMs());
        data.put("warnings", warnings);
        data.put("storeSize", store.size());
        data.put("chunks", metaList);  // 每块的完整元信息回显，供前端确认
        return data;
    }

    /** 列出已入库切块及其元信息，可按 archiveId / typeId / category 过滤 */
    public Map<String, Object> list(String archiveId, String typeId, String category) {
        List<KnowledgeChunk> chunks = store.list(archiveId, typeId, category);
        List<Map<String, Object>> metaList = new ArrayList<>();
        for (KnowledgeChunk c : chunks) {
            Map<String, Object> m = c.metadata();
            m.put("content", c.content());
            metaList.add(m);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", metaList.size());
        data.put("storeSize", store.size());
        data.put("chunks", metaList);
        return data;
    }

    /** 删除一篇文档（archiveId）下的全部切块 */
    public Map<String, Object> delete(String archiveId) {
        int removed = store.deleteByArchiveId(archiveId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("archiveId", archiveId);
        data.put("removed", removed);
        data.put("storeSize", store.size());
        return data;
    }

    /** 文本转向量（调试） */
    public EmbeddingService.EmbedResult embed(List<String> texts) {
        return embedding.embed(texts);
    }

    /** 重排（调试） */
    public Map<String, Object> rerank(String query, List<String> docs) {
        if (query == null || docs == null || docs.isEmpty()) {
            throw new IllegalArgumentException("query 与 documents 不能为空");
        }
        List<Double> scores = vllm.rerank(query, docs);
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < docs.size(); i++) {
            Double score = i < scores.size() ? scores.get(i) : null;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("index", i);
            m.put("document", docs.get(i));
            m.put("relevanceScore", score);
            items.add(m);
        }
        items.sort((x, y) -> Double.compare((Double) y.get("relevanceScore"), (Double) x.get("relevanceScore")));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("model", embedding.model());
        data.put("results", items);
        return data;
    }

    /** typeId 优先；只传 category 时按名称匹配，不存在则自动创建类型 */
    private KnowledgeType resolveType(KnowledgeIndexRequest req) {
        String typeId = req.typeId;
        if (typeId != null && !typeId.isBlank()) {
            return catalog.requireType(typeId.trim());
        }
        String category = req.category;
        if (category == null || category.isBlank()) {
            throw new IllegalArgumentException("typeId 或 category 必填，请先在「RAG 知识管理」中选择一个类型");
        }
        return catalog.findOrCreateByName(category);
    }

    /** 同一「文档标题 + 知识类型 ID」生成稳定 archiveId，保证重复入库幂等且类型改名不失效 */
    private static String stableArchiveId(String title, String typeId) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((title + "|" + typeId).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("doc-");
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return "doc-" + Integer.toHexString((title + "|" + typeId).hashCode());
        }
    }
}
