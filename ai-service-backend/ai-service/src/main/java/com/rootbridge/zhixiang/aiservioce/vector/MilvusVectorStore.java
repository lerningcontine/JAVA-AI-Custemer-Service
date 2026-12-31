package com.rootbridge.zhixiang.aiservioce.vector;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import io.milvus.v2.client.ConnectConfig;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.ConsistencyLevel;
import io.milvus.v2.common.DataType;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.collection.request.AddFieldReq;
import io.milvus.v2.service.collection.request.CreateCollectionReq;
import io.milvus.v2.service.collection.request.DropCollectionReq;
import io.milvus.v2.service.collection.request.HasCollectionReq;
import io.milvus.v2.service.collection.request.LoadCollectionReq;
import io.milvus.v2.service.vector.request.DeleteReq;
import io.milvus.v2.service.vector.request.QueryReq;
import io.milvus.v2.service.vector.request.SearchReq;
import io.milvus.v2.service.vector.request.UpsertReq;
import io.milvus.v2.service.vector.request.data.FloatVec;
import io.milvus.v2.service.vector.response.QueryResp;
import io.milvus.v2.service.vector.response.SearchResp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Milvus 向量库实现（Milvus 2.5.x，collection = rag.milvus.collection，默认 ai_knowledge_chunks）。
 *
 * <p>集合结构：主键 chunkId(VarChar)，向量 vector(FloatVector(dim) + AUTOINDEX/COSINE)，
 * 其余为标量元信息字段；typeId / category / level / archiveId 建 INVERTED 索引，
 * 检索时的类型过滤、密级过滤（clearance）全部下推为 Milvus scalar filter，由服务端过滤后再做 ANN 召回。</p>
 *
 * <p>数值字段用 -1 作为“未提供”的哨兵（startPos/endPos/length/chunkSize/chunkOverlap），读出时还原为 null；
 * 字符串字段空值落库为空串。</p>
 */
@Repository
@ConditionalOnProperty(prefix = "rag.milvus", name = "enabled", havingValue = "true")
public class MilvusVectorStore implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(MilvusVectorStore.class);

    // 字段名（Milvus 列名，避免与保留字冲突）
    static final String F_CHUNK_ID = "chunkId";
    static final String F_VECTOR = "vector";
    static final String F_ARCHIVE_ID = "archiveId";
    static final String F_TITLE = "title";
    static final String F_TYPE_ID = "typeId";
    static final String F_CATEGORY = "category";
    static final String F_LEVEL = "level";
    static final String F_REMARK = "remark";
    static final String F_FILE_TYPE = "fileType";
    static final String F_IDX = "idx";
    static final String F_START = "startPos";
    static final String F_END = "endPos";
    static final String F_LENGTH = "chunkLength";
    static final String F_CONTENT = "content";
    static final String F_STRATEGY = "strategy";
    static final String F_CHUNK_SIZE = "chunkSize";
    static final String F_CHUNK_OVERLAP = "chunkOverlap";
    static final String F_MODEL = "model";
    static final String F_DIMENSION = "dimension";
    static final String F_CREATED_AT = "createdAt";

    /** 检索/列表返回的标量字段（不含向量，避免响应过大） */
    private static final List<String> SCALAR_FIELDS = List.of(
            F_CHUNK_ID, F_ARCHIVE_ID, F_TITLE, F_TYPE_ID, F_CATEGORY, F_LEVEL, F_REMARK, F_FILE_TYPE,
            F_IDX, F_START, F_END, F_LENGTH, F_CONTENT, F_STRATEGY, F_CHUNK_SIZE, F_CHUNK_OVERLAP,
            F_MODEL, F_DIMENSION, F_CREATED_AT);

    /** Milvus query 单次最大返回窗口（standalone 默认 16384） */
    private static final long QUERY_WINDOW = 16384L;
    /**
     * 常规读取使用的一致性级别：SESSION。
     * STRONG 在 Milvus standalone 上每次查询都要等待全局时间戳同步，实测固定多出 ~300-450ms
     * （知识类型 / 文档列表 / 检索接口都因此变慢到 350ms+）；SESSION 实测仅 10-30ms。
     * 但 SESSION 下新写入的数据约有 200~260ms 才对查询可见（实测），因此写入后的极短窗口内
     * 读取会临时切回 STRONG 等待同步（见 {@link #readConsistency()}），兼顾速度与新鲜度。
     */
    private static final ConsistencyLevel CONSISTENCY = ConsistencyLevel.SESSION;
    /** 写入后保持强一致读取的时间窗（覆盖实测 ~260ms 的同步延迟并留足余量） */
    private static final long FRESH_WINDOW_MS = 1500L;
    /** 最近一次写入/删除的时间戳（毫秒），用于写入后的短暂强一致读取 */
    private volatile long lastWriteAt = 0L;
    /** 单次 upsert 行数上限（避免 gRPC 报文过大） */
    private static final int UPSERT_BATCH = 200;

    private final MilvusClientV2 client;
    private final String collection;
    private final int dimension;

    @Autowired
    public MilvusVectorStore(RagProperties props) {
        RagProperties.Milvus cfg = props.getMilvus();
        this.collection = cfg.getCollection();
        this.dimension = cfg.getDimension();
        this.client = connectWithRetry(cfg);
        ensureCollection();
        log.info("Milvus 向量库已就绪：uri={} collection={} dimension={} 当前切块数={}",
                cfg.getUri(), collection, dimension, size());
    }

    private MilvusClientV2 connectWithRetry(RagProperties.Milvus cfg) {
        int attempts = Math.max(1, cfg.getConnectRetries());
        RuntimeException last = null;
        for (int i = 1; i <= attempts; i++) {
            MilvusClientV2 c = null;
            try {
                ConnectConfig.ConnectConfigBuilder<?, ?> b = ConnectConfig.builder()
                        .uri(cfg.getUri())
                        .dbName(cfg.getDatabase() == null || cfg.getDatabase().isBlank() ? "default" : cfg.getDatabase())
                        .connectTimeoutMs(cfg.getConnectTimeoutMs());
                if (cfg.getToken() != null && !cfg.getToken().isBlank()) {
                    b.token(cfg.getToken().trim());
                }
                c = new MilvusClientV2(b.build());
                c.hasCollection(HasCollectionReq.builder().collectionName(collection).build());
                return c;
            } catch (RuntimeException e) {
                last = e;
                if (c != null) {
                    try {
                        c.close();
                    } catch (Exception ignored) {
                        // ignore
                    }
                }
                if (i < attempts) {
                    log.warn("连接 Milvus({}) 失败（第 {}/{} 次）：{}；{}ms 后重试",
                            cfg.getUri(), i, attempts, e.getMessage(), cfg.getConnectRetryIntervalMs());
                    try {
                        Thread.sleep(cfg.getConnectRetryIntervalMs());
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        throw new IllegalStateException("无法连接 Milvus(" + cfg.getUri() + ")，请先启动 Milvus：cd ~/milvus && docker compose up -d。"
                + "如临时需要退回进程内向量库，可设置 RAG_MILVUS_ENABLED=false。原因：" + (last == null ? "未知" : last.getMessage()), last);
    }

    private void ensureCollection() {
        boolean exists = Boolean.TRUE.equals(client.hasCollection(
                HasCollectionReq.builder().collectionName(collection).build()));
        if (exists) {
            return;
        }
        synchronized (this) {
            if (Boolean.TRUE.equals(client.hasCollection(
                    HasCollectionReq.builder().collectionName(collection).build()))) {
                return;
            }
            CreateCollectionReq.CollectionSchema schema = client.createSchema();
            schema.addField(AddFieldReq.builder().fieldName(F_CHUNK_ID)
                    .dataType(DataType.VarChar).maxLength(256)
                    .isPrimaryKey(true).autoID(false).build());
            schema.addField(AddFieldReq.builder().fieldName(F_VECTOR)
                    .dataType(DataType.FloatVector).dimension(dimension).build());
            schema.addField(varchar(F_ARCHIVE_ID, 128));
            schema.addField(varchar(F_TITLE, 1024));
            schema.addField(varchar(F_TYPE_ID, 64));
            schema.addField(varchar(F_CATEGORY, 512));
            schema.addField(varchar(F_LEVEL, 8));
            schema.addField(varchar(F_REMARK, 2048));
            schema.addField(varchar(F_FILE_TYPE, 64));
            schema.addField(int32(F_IDX));
            schema.addField(int32(F_START));
            schema.addField(int32(F_END));
            schema.addField(int32(F_LENGTH));
            schema.addField(varchar(F_CONTENT, 65535));
            schema.addField(varchar(F_STRATEGY, 64));
            schema.addField(int32(F_CHUNK_SIZE));
            schema.addField(int32(F_CHUNK_OVERLAP));
            schema.addField(varchar(F_MODEL, 128));
            schema.addField(int32(F_DIMENSION));
            schema.addField(AddFieldReq.builder().fieldName(F_CREATED_AT)
                    .dataType(DataType.Int64).build());

            List<IndexParam> indexes = new ArrayList<>();
            indexes.add(IndexParam.builder().fieldName(F_VECTOR).indexName("vector_idx")
                    .indexType(IndexParam.IndexType.AUTOINDEX).metricType(IndexParam.MetricType.COSINE).build());
            for (String field : List.of(F_TYPE_ID, F_CATEGORY, F_LEVEL, F_ARCHIVE_ID)) {
                indexes.add(IndexParam.builder().fieldName(field).indexName(field + "_idx")
                        .indexType(IndexParam.IndexType.INVERTED).build());
            }
            client.createCollection(CreateCollectionReq.builder()
                    .collectionName(collection)
                    .description("RAG 向量知识库切块（bge-m3 1024 维，COSINE）")
                    .collectionSchema(schema)
                    .indexParams(indexes)
                    .consistencyLevel(CONSISTENCY)
                    .build());
            client.loadCollection(LoadCollectionReq.builder().collectionName(collection).build());
            log.info("已创建 Milvus 集合并加载：{}（dim={}，COSINE，标量索引 {}）",
                    collection, dimension, List.of(F_TYPE_ID, F_CATEGORY, F_LEVEL, F_ARCHIVE_ID));
        }
    }

    private static AddFieldReq varchar(String name, int maxLength) {
        return AddFieldReq.builder().fieldName(name).dataType(DataType.VarChar).maxLength(maxLength).build();
    }

    private static AddFieldReq int32(String name) {
        return AddFieldReq.builder().fieldName(name).dataType(DataType.Int32).build();
    }

    // ================= 写入 =================

    /** 当前读取应使用的一致性级别：刚写入后的短窗口用 STRONG 等同步，其余时间用 SESSION 保证速度 */
    private ConsistencyLevel readConsistency() {
        long w = lastWriteAt;
        return (w > 0 && System.currentTimeMillis() - w < FRESH_WINDOW_MS)
                ? ConsistencyLevel.STRONG : CONSISTENCY;
    }

    private void markWrite() {
        lastWriteAt = System.currentTimeMillis();
    }

    @Override
    public void upsert(List<KnowledgeChunk> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return;
        }
        for (int from = 0; from < chunks.size(); from += UPSERT_BATCH) {
            int to = Math.min(chunks.size(), from + UPSERT_BATCH);
            List<JsonObject> rows = new ArrayList<>(to - from);
            for (int i = from; i < to; i++) {
                rows.add(toRow(chunks.get(i)));
            }
            client.upsert(UpsertReq.builder().collectionName(collection).data(rows).build());
        }
        markWrite();
    }

    private JsonObject toRow(KnowledgeChunk c) {
        JsonObject row = new JsonObject();
        row.addProperty(F_CHUNK_ID, c.chunkId());
        JsonArray vec = new JsonArray();
        if (c.vector() != null) {
            for (float f : c.vector()) {
                vec.add(f);
            }
        }
        row.add(F_VECTOR, vec);
        row.addProperty(F_ARCHIVE_ID, nn(c.archiveId()));
        row.addProperty(F_TITLE, nn(c.title()));
        row.addProperty(F_TYPE_ID, nn(c.typeId()));
        row.addProperty(F_CATEGORY, nn(c.category()));
        row.addProperty(F_LEVEL, DataLevel.fromStored(c.level()).name());
        row.addProperty(F_REMARK, nn(c.remark()));
        row.addProperty(F_FILE_TYPE, nn(c.fileType()));
        row.addProperty(F_IDX, c.index());
        row.addProperty(F_START, c.start() == null ? -1 : c.start());
        row.addProperty(F_END, c.end() == null ? -1 : c.end());
        row.addProperty(F_LENGTH, c.length() == null ? -1 : c.length());
        row.addProperty(F_CONTENT, nn(c.content()));
        row.addProperty(F_STRATEGY, nn(c.strategy()));
        row.addProperty(F_CHUNK_SIZE, c.chunkSize() == null ? -1 : c.chunkSize());
        row.addProperty(F_CHUNK_OVERLAP, c.chunkOverlap() == null ? -1 : c.chunkOverlap());
        row.addProperty(F_MODEL, nn(c.model()));
        row.addProperty(F_DIMENSION, c.dimension());
        row.addProperty(F_CREATED_AT, c.createdAt());
        return row;
    }

    // ================= 检索 =================

    @Override
    public List<Hit> search(float[] queryVector, int limit, String typeId, String category, DataLevel clearance) {
        return searchByLevels(queryVector, limit, typeId, category, DataLevel.accessibleLevels(clearance));
    }

    @Override
    public List<Hit> searchByLevels(float[] queryVector, int limit, String typeId, String category,
                                    List<DataLevel> allowedLevels) {
        if (limit <= 0) {
            return new ArrayList<>();
        }
        // 可检索等级为空：没有任何可命中的切块，直接返回空，避免生成非法过滤表达式
        if (allowedLevels != null && allowedLevels.isEmpty()) {
            return new ArrayList<>();
        }
        String filter = buildFilterByLevels(null, typeId, category, allowedLevels);
        SearchReq.SearchReqBuilder<?, ?> b = SearchReq.builder()
                .collectionName(collection)
                .annsField(F_VECTOR)
                .metricType(IndexParam.MetricType.COSINE)
                .topK(limit)
                .outputFields(SCALAR_FIELDS)
                .data(List.of(new FloatVec(queryVector)))
                .consistencyLevel(readConsistency());
        if (!filter.isEmpty()) {
            b.filter(filter);
        }
        SearchResp resp = client.search(b.build());
        List<Hit> hits = new ArrayList<>();
        if (resp == null || resp.getSearchResults() == null || resp.getSearchResults().isEmpty()) {
            return hits;
        }
        for (SearchResp.SearchResult r : resp.getSearchResults().get(0)) {
            KnowledgeChunk c = fromEntity(r.getEntity(), new float[0]);
            if (c == null) {
                continue;
            }
            hits.add(new Hit(c, r.getScore() == null ? 0.0 : r.getScore()));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        return hits.size() <= limit ? hits : new ArrayList<>(hits.subList(0, limit));
    }

    // ================= 查询 / 列表 =================

    @Override
    public List<KnowledgeChunk> list(String archiveId, String typeId, String category) {
        String filter = buildFilter(archiveId, typeId, category, (DataLevel) null);
        List<KnowledgeChunk> out = queryChunks(filter, SCALAR_FIELDS, new float[0]);
        out.sort(Comparator.comparing(KnowledgeChunk::archiveId).thenComparingInt(KnowledgeChunk::index));
        return out;    }

    @Override
    public KnowledgeChunk findById(String chunkId) {
        if (chunkId == null || chunkId.isBlank()) {
            return null;
        }
        String filter = F_CHUNK_ID + " == \"" + escape(chunkId.trim()) + "\"";
        List<KnowledgeChunk> chunks = queryChunks(filter, SCALAR_FIELDS, new float[0]);
        return chunks.isEmpty() ? null : chunks.get(0);
    }

    @Override
    public int deleteByArchiveId(String archiveId) {
        String filter = F_ARCHIVE_ID + " == \"" + escape(archiveId) + "\"";
        int removed = countByFilter(filter);
        if (removed > 0) {
            client.delete(DeleteReq.builder().collectionName(collection).filter(filter).build());
            markWrite();
        }
        return removed;
    }

    @Override
    public int deleteByTypeId(String typeId) {
        String filter = F_TYPE_ID + " == \"" + escape(typeId) + "\"";
        int removed = countByFilter(filter);
        if (removed > 0) {
            client.delete(DeleteReq.builder().collectionName(collection).filter(filter).build());
            markWrite();
        }
        return removed;
    }

    @Override
    public int renameType(String typeId, String newName) {
        if (typeId == null || typeId.isBlank() || newName == null) {
            return 0;
        }
        String filter = F_TYPE_ID + " == \"" + escape(typeId) + "\"";
        List<String> fields = new ArrayList<>(SCALAR_FIELDS);
        fields.add(F_VECTOR);
        List<KnowledgeChunk> chunks = queryChunks(filter, fields, null);
        List<KnowledgeChunk> updated = new ArrayList<>();
        for (KnowledgeChunk c : chunks) {
            if (!newName.equals(c.category())) {
                updated.add(c.withCategory(newName));
            }
        }
        if (!updated.isEmpty()) {
            upsert(updated);
        }
        return updated.size();
    }

    /**
     * 修改某个知识类型下全部切块的资料等级：带向量查回该类型的全部切块，替换 level 后原主键 upsert。
     * Milvus 不支持标量字段原地更新，只能整行重写；向量原样带回，不调用嵌入模型（无额外向量化开销）。
     */
    @Override
    public int updateLevelByTypeId(String typeId, DataLevel level) {
        if (typeId == null || typeId.isBlank() || level == null) {
            return 0;
        }
        String filter = F_TYPE_ID + " == \"" + escape(typeId) + "\"";
        List<String> fields = new ArrayList<>(SCALAR_FIELDS);
        fields.add(F_VECTOR);
        List<KnowledgeChunk> chunks = queryChunks(filter, fields, null);
        if (chunks.isEmpty()) {
            return 0;
        }
        List<KnowledgeChunk> updated = new ArrayList<>();
        for (KnowledgeChunk c : chunks) {
            if (!level.name().equals(DataLevel.fromStored(c.level()).name())) {
                updated.add(c.withLevel(level.name()));
            }
        }
        if (!updated.isEmpty()) {
            upsert(updated);
        }
        return chunks.size();
    }

    @Override
    public int size() {
        return countByFilter("");
    }

    /**
     * 轻量统计：只查询 typeId / archiveId 两列做内存聚合，不拉取 content 等大字段。
     */
    @Override
    public Map<String, int[]> typeStats() {
        QueryReq req = QueryReq.builder()
                .collectionName(collection)
                .filter(F_CHUNK_ID + " != \"\"")
                .outputFields(List.of(F_TYPE_ID, F_ARCHIVE_ID))
                .limit(QUERY_WINDOW)
                .consistencyLevel(readConsistency())
                .build();
        QueryResp resp = client.query(req);
        Map<String, int[]> stats = new LinkedHashMap<>();
        Map<String, Set<String>> archives = new LinkedHashMap<>();
        if (resp != null && resp.getQueryResults() != null) {
            for (QueryResp.QueryResult q : resp.getQueryResults()) {
                Map<String, Object> e = q.getEntity();
                if (e == null) {
                    continue;
                }
                String typeId = str(e.get(F_TYPE_ID));
                if (typeId == null || typeId.isBlank()) {
                    continue;
                }
                int[] s = stats.computeIfAbsent(typeId, k -> new int[]{0, 0});
                s[1]++;
                if (archives.computeIfAbsent(typeId, k -> new HashSet<>()).add(str(e.get(F_ARCHIVE_ID)))) {
                    s[0]++;
                }
            }
        }
        return stats;
    }

    @Override
    public String backend() {
        return "milvus";
    }

    /** 供健康检查展示的集合信息 */
    public Map<String, Object> collectionInfo() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("backend", backend());
        m.put("collection", collection);
        m.put("dimension", dimension);
        m.put("metric", "COSINE");
        return m;
    }

    // ================= 内部工具 =================

    /**
     * 同 {@link #buildFilter(String, String, String, DataLevel)}，clearance 按层级语义展开为可访问等级集合
     * （如 L2 → L2/L3/L4）；clearance 为 null 表示不按等级过滤。
     */
    public static String buildFilter(String archiveId, String typeId, String category, DataLevel clearance) {
        return buildFilterByLevels(archiveId, typeId, category, DataLevel.accessibleLevels(clearance));
    }

    /**
     * 按等级集合组装过滤条件：allowedLevels 非 null 时追加 {@code level in [...]}（如角色仅可访问 L3、L4）；
     * null 表示不按等级过滤（管理端检索测试不传 clearance 的场景）；空集合表示没有任何可访问等级。
     */
    public static String buildFilterByLevels(String archiveId, String typeId, String category,
                                             List<DataLevel> allowedLevels) {
        List<String> conds = new ArrayList<>();
        if (notBlank(archiveId)) {
            conds.add(F_ARCHIVE_ID + " == \"" + escape(archiveId) + "\"");
        }
        if (notBlank(typeId)) {
            conds.add(F_TYPE_ID + " == \"" + escape(typeId) + "\"");
        }
        if (notBlank(category)) {
            conds.add(F_CATEGORY + " == \"" + escape(category) + "\"");
        }
        if (allowedLevels != null) {
            List<String> allowed = new ArrayList<>();
            for (DataLevel l : allowedLevels) {
                if (l != null) {
                    allowed.add("\"" + l.name() + "\"");
                }
            }
            if (allowed.isEmpty()) {
                // 没有任何可访问等级：强制恒假条件
                conds.add(F_LEVEL + " == \"\"");
            } else {
                conds.add(F_LEVEL + " in [" + String.join(", ", allowed) + "]");
            }
        }
        return String.join(" && ", conds);
    }

    private List<KnowledgeChunk> queryChunks(String filter, List<String> outputFields, float[] defaultVector) {
        QueryReq req = QueryReq.builder()
                .collectionName(collection)
                .filter(filter == null || filter.isEmpty() ? F_CHUNK_ID + " != \"\"" : filter)
                .outputFields(outputFields)
                .limit(QUERY_WINDOW)
                .consistencyLevel(readConsistency())
                .build();
        QueryResp resp = client.query(req);
        List<KnowledgeChunk> out = new ArrayList<>();
        if (resp == null || resp.getQueryResults() == null) {
            return out;
        }
        boolean withVector = outputFields.contains(F_VECTOR);
        for (QueryResp.QueryResult q : resp.getQueryResults()) {
            KnowledgeChunk c = fromEntity(q.getEntity(), withVector ? null : defaultVector);
            if (c != null) {
                out.add(c);
            }
        }
        return out;
    }

    private int countByFilter(String filter) {
        QueryReq req = QueryReq.builder()
                .collectionName(collection)
                .filter(filter == null || filter.isEmpty() ? F_CHUNK_ID + " != \"\"" : filter)
                .outputFields(List.of("count(*)"))
                .consistencyLevel(readConsistency())
                .build();
        QueryResp resp = client.query(req);
        if (resp == null || resp.getQueryResults() == null || resp.getQueryResults().isEmpty()) {
            return 0;
        }
        Object v = resp.getQueryResults().get(0).getEntity() == null ? null
                : resp.getQueryResults().get(0).getEntity().get("count(*)");
        return v instanceof Number n ? n.intValue() : 0;
    }

    /** 把 Milvus 行记录还原为 KnowledgeChunk（哨兵 -1 还原为 null；vector 缺失时用 defaultVector） */
    private static KnowledgeChunk fromEntity(Map<String, Object> e, float[] defaultVector) {
        if (e == null) {
            return null;
        }
        String chunkId = str(e.get(F_CHUNK_ID));
        if (chunkId == null || chunkId.isEmpty()) {
            return null;
        }
        float[] vector = defaultVector != null ? defaultVector : floats(e.get(F_VECTOR));
        int startRaw = intVal(e.get(F_START), -1);
        int endRaw = intVal(e.get(F_END), -1);
        int lenRaw = intVal(e.get(F_LENGTH), -1);
        int csRaw = intVal(e.get(F_CHUNK_SIZE), -1);
        int coRaw = intVal(e.get(F_CHUNK_OVERLAP), -1);
        return new KnowledgeChunk(
                chunkId,
                str(e.get(F_ARCHIVE_ID)),
                str(e.get(F_TITLE)),
                str(e.get(F_TYPE_ID)),
                str(e.get(F_CATEGORY)),
                DataLevel.fromStored(str(e.get(F_LEVEL))).name(),
                nn(str(e.get(F_REMARK))),
                str(e.get(F_FILE_TYPE)),
                intVal(e.get(F_IDX), 0),
                startRaw < 0 ? null : startRaw,
                endRaw < 0 ? null : endRaw,
                lenRaw < 0 ? null : lenRaw,
                str(e.get(F_CONTENT)),
                vector == null ? new float[0] : vector,
                str(e.get(F_STRATEGY)),
                csRaw < 0 ? null : csRaw,
                coRaw < 0 ? null : coRaw,
                str(e.get(F_MODEL)),
                intVal(e.get(F_DIMENSION), vector == null ? 0 : vector.length),
                longVal(e.get(F_CREATED_AT)));
    }

    private static float[] floats(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof float[] f) {
            return f;
        }
        if (o instanceof JsonElement je && je.isJsonArray()) {
            JsonArray a = je.getAsJsonArray();
            float[] f = new float[a.size()];
            for (int i = 0; i < f.length; i++) {
                f[i] = a.get(i).getAsFloat();
            }
            return f;
        }
        if (o instanceof List<?> list) {
            float[] f = new float[list.size()];
            for (int i = 0; i < f.length; i++) {
                Object x = list.get(i);
                f[i] = x instanceof Number n ? n.floatValue() : Float.parseFloat(String.valueOf(x));
            }
            return f;
        }
        return null;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String nn(String s) {
        return s == null ? "" : s;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static int intVal(Object o, int def) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        if (o != null) {
            try {
                return Integer.parseInt(String.valueOf(o));
            } catch (NumberFormatException ignored) {
                return def;
            }
        }
        return def;
    }

    private static long longVal(Object o) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        if (o != null) {
            try {
                return Long.parseLong(String.valueOf(o));
            } catch (NumberFormatException ignored) {
                return 0L;
            }
        }
        return 0L;
    }

    /** Milvus 表达式字符串字面量转义（反斜杠与双引号） */
    public static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** 从 Milvus 中删除当前集合（仅测试/运维重置使用，业务不调用） */
    public void dropCollection() {
        client.dropCollection(DropCollectionReq.builder().collectionName(collection).build());
    }

    public void close() {
        try {
            client.close();
        } catch (Exception ignored) {
            // ignore
        }
    }
}
