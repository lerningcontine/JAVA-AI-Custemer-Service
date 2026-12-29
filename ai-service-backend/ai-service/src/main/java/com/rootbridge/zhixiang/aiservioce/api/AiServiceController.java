package com.rootbridge.zhixiang.aiservioce.api;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.service.EmbeddingService;
import com.rootbridge.zhixiang.aiservioce.service.KnowledgeCatalogService;
import com.rootbridge.zhixiang.aiservioce.service.RetrievalService;
import com.rootbridge.zhixiang.aiservioce.service.RetrievalSettings;
import com.rootbridge.zhixiang.aiservioce.vector.DataLevel;
import com.rootbridge.zhixiang.aiservioce.vector.KnowledgeChunk;
import com.rootbridge.zhixiang.aiservioce.vector.KnowledgeType;
import com.rootbridge.zhixiang.aiservioce.vector.VectorStore;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 向量知识库接口（经网关 /user-serv/ai-serv/** 鉴权 + AdminRoleFilter 角色核验）。
 * 核心入口 POST /api/knowledge/index：把「直接插入」或「切块」后的内容连同类型、备注等元信息向量化入库。
 * 知识类型的新建 / 编辑 / 删除见 {@link KnowledgeTypeController}。
 */
@RestController
@RequestMapping("/api")
public class AiServiceController {

    private final EmbeddingService embedding;
    private final VllmClient vllm;
    private final VectorStore store;
    private final RagProperties rag;
    private final KnowledgeCatalogService catalog;
    private final RetrievalService retrieval;
    private final RetrievalSettings retrievalSettings;

    public AiServiceController(EmbeddingService embedding, VllmClient vllm,
                               VectorStore store, RagProperties rag,
                               KnowledgeCatalogService catalog, RetrievalService retrieval,
                               RetrievalSettings retrievalSettings) {
        this.embedding = embedding;
        this.vllm = vllm;
        this.store = store;
        this.rag = rag;
        this.catalog = catalog;
        this.retrieval = retrieval;
        this.retrievalSettings = retrievalSettings;
    }

    /**
     * 内容入库（直接插入的整块，或切块结果均可）。
     * 请求体：{ typeId? | category?, title, remark?, fileType?, strategy?, chunkSize?, chunkOverlap?,
     *          archiveId?, replace?, chunks:[{index,start,end,length,text}] }
     * typeId 优先；只传 category（类型名称）时按名称匹配，不存在则自动创建类型。
     * 每个切块都会带上 typeId / category（类型名）与 remark 两个业务元信息，以及来源/偏移/策略/模型等溯源信息。
     * replace 默认 true：同一 archiveId 重新入库时先清除旧切块，避免文档变短后残留高位旧块。
     */
    @PostMapping("/knowledge/index")
    public ApiResponse<Map<String, Object>> index(@RequestBody Map<String, Object> body) {
        String typeId = str(body.get("typeId"));
        KnowledgeType type;
        if (typeId != null && !typeId.isBlank()) {
            type = catalog.requireType(typeId.trim());
        } else {
            String category = str(body.get("category"));
            if (category == null || category.isBlank()) {
                throw new IllegalArgumentException("typeId 或 category 必填，请先在「RAG 知识管理」中选择一个类型");
            }
            type = catalog.findOrCreateByName(category);
        }
        String remark = str(body.get("remark"));
        if (remark != null && remark.length() > 500) {
            throw new IllegalArgumentException("备注不能超过 500 字");
        }
        // 资料密级：L1 最高（绝密）~ L4 最低（公开），创建时设置，未指定默认 L4
        DataLevel level = DataLevel.parseOrDefault(str(body.get("level")));
        String title = str(body.get("title"));
        if (title == null || title.isBlank()) {
            title = "未命名文档";
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> chunks = (List<Map<String, Object>>) body.get("chunks");
        if (chunks == null || chunks.isEmpty()) {
            throw new IllegalArgumentException("chunks 不能为空，请先提取内容或切块");
        }
        String archiveId = str(body.get("archiveId"));
        if (archiveId == null || archiveId.isBlank()) {
            archiveId = stableArchiveId(title, type.id());
        }

        // 跳过空文本切块，避免零向量污染检索结果
        List<Map<String, Object>> validChunks = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            String t = str(chunks.get(i).get("text"));
            if (t == null || t.isBlank()) {
                warnings.add("第 " + i + " 块内容为空，已跳过不入库");
                continue;
            }
            validChunks.add(chunks.get(i));
            texts.add(t);
        }
        if (validChunks.isEmpty()) {
            throw new IllegalArgumentException("所有切块内容均为空，无法入库");
        }
        EmbeddingService.EmbedResult embedded = embedding.embed(texts);
        warnings.addAll(embedded.warnings());

        Integer chunkSizeVal = intVal(body.get("chunkSize"));
        Integer overlap = intVal(body.get("chunkOverlap"));
        String strategy = str(body.get("strategy"));
        String fileType = str(body.get("fileType"));
        boolean replace = !"false".equalsIgnoreCase(String.valueOf(body.getOrDefault("replace", "true")));
        int replaced = replace ? store.deleteByArchiveId(archiveId) : 0;
        long now = System.currentTimeMillis();

        List<KnowledgeChunk> records = new ArrayList<>();
        List<Map<String, Object>> metaList = new ArrayList<>();
        for (int i = 0; i < validChunks.size(); i++) {
            Map<String, Object> c = validChunks.get(i);
            int idx = intVal(c.get("index")) == null ? i : intVal(c.get("index"));
            String chunkId = archiveId + ":" + idx;
            KnowledgeChunk kc = new KnowledgeChunk(
                    chunkId, archiveId, title, type.id(), type.name(), level.name(), remark == null ? "" : remark, fileType,
                    idx, intVal(c.get("start")), intVal(c.get("end")), intVal(c.get("length")),
                    texts.get(i), embedded.vectors().get(i), strategy,
                    chunkSizeVal, overlap, embedded.model(), embedded.dimension(), now);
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
        data.put("strategy", strategy);
        data.put("indexed", records.size());
        data.put("skipped", chunks.size() - records.size());
        data.put("replaced", replaced);
        data.put("model", embedded.model());
        data.put("dimension", embedded.dimension());
        data.put("elapsedMs", embedded.elapsedMs());
        data.put("warnings", warnings);
        data.put("storeSize", store.size());
        data.put("chunks", metaList);  // 每块的完整元信息回显，供前端确认
        return ApiResponse.ok(data);
    }

    /** 列出已入库切块及其元信息，可按 archiveId / typeId / category 过滤 */
    @GetMapping("/knowledge/list")
    public ApiResponse<Map<String, Object>> list(
            @RequestParam(required = false) String archiveId,
            @RequestParam(required = false) String typeId,
            @RequestParam(required = false) String category) {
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
        return ApiResponse.ok(data);
    }

    /** 语义检索：问题向量化 → COSINE 候选 → 可选重排；typeId / category 用于按知识类型过滤 */
    @PostMapping("/knowledge/search")
    public ApiResponse<Map<String, Object>> search(@RequestBody Map<String, Object> body) {
        String question = str(body.get("question"));
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question 不能为空");
        }
        String typeId = str(body.get("typeId"));
        String category = str(body.get("category"));
        if (typeId != null && !typeId.isBlank()) {
            typeId = catalog.requireType(typeId.trim()).id();
            category = null;  // 指定类型 ID 时以 ID 为准
        }
        // 可访问密级：传入 clearance 时仅返回密级不高于它的切块（如 L2 可访问 L2/L3/L4，不可访问 L1）
        DataLevel clearance = DataLevel.parseNullable(str(body.get("clearance")));
        int topK = intVal(body.get("topK")) == null ? rag.getTopK() : intVal(body.get("topK"));
        boolean rerank = !"false".equalsIgnoreCase(String.valueOf(body.getOrDefault("rerank", "true")));
        // 阈值：默认用「RAG 知识管理」保存的全局阈值；检索测试可传 scoreThreshold 临时覆盖（不落盘）
        Double thresholdOverride = dblVal(body.get("scoreThreshold"));
        double effectiveThreshold = retrieval.resolveThreshold(thresholdOverride);

        List<VectorStore.Hit> hits = retrieval.search(question, typeId, category, clearance, topK, rerank, thresholdOverride);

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
        return ApiResponse.ok(data);
    }

    @DeleteMapping("/knowledge/archive/{archiveId}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String archiveId) {
        int removed = store.deleteByArchiveId(archiveId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("archiveId", archiveId);
        data.put("removed", removed);
        data.put("storeSize", store.size());
        return ApiResponse.ok(data);
    }

    /** 文本转向量（调试） */
    @PostMapping("/embed")
    public ApiResponse<EmbeddingService.EmbedResult> embed(@RequestBody Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        List<String> texts = (List<String>) body.get("texts");
        return ApiResponse.ok(embedding.embed(texts));
    }

    /** 重排（调试） */
    @PostMapping("/rerank")
    public ApiResponse<Map<String, Object>> rerank(@RequestBody Map<String, Object> body) {
        String query = str(body.get("query"));
        @SuppressWarnings("unchecked")
        List<String> docs = (List<String>) body.get("documents");
        if (query == null || docs == null || docs.isEmpty()) {
            throw new IllegalArgumentException("query 与 documents 不能为空");
        }
        List<Double> scores = vllm.rerank(query, docs);
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < docs.size(); i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("index", i);
            m.put("document", docs.get(i));
            m.put("relevanceScore", scores.get(i));
            items.add(m);
        }
        items.sort((x, y) -> Double.compare((Double) y.get("relevanceScore"), (Double) x.get("relevanceScore")));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("model", embedding.model());
        data.put("results", items);
        return ApiResponse.ok(data);
    }

    @GetMapping("/health")
    public ApiResponse<Map<String, Object>> health() {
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
        return ApiResponse.ok(m);
    }

    /** 供前端下拉使用的配置：可选知识类型（含统计）与检索参数 */
    @GetMapping("/config")
    public ApiResponse<Map<String, Object>> config() {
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
        return ApiResponse.ok(m);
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

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Integer intVal(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double dblVal(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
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
