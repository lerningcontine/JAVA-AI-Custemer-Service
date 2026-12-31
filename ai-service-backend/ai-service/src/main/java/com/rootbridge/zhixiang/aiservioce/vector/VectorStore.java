package com.rootbridge.zhixiang.aiservioce.vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 向量存储抽象：后续替换为 MilvusVectorStore 时业务层无需改动 */
public interface VectorStore {

    /** 按 chunkId 幂等写入 */
    void upsert(List<KnowledgeChunk> chunks);

    /**
     * COSINE 检索；typeId 非空时按知识类型 ID 过滤，category 非空时按类型名称过滤，
     * clearance 非空时按可访问密级过滤（仅返回密级不高于 clearance 的切块，见 {@link DataLevel#accessible}）。
     * 过滤条件应向 Milvus 的 scalar filter 下推。
     */
    List<Hit> search(float[] queryVector, int limit, String typeId, String category, DataLevel clearance);

    /**
     * 按角色可访问等级集合检索：仅返回 level 在 allowedLevels 中的切块（如角色只勾选 ["L3","L4"]，
     * 则只命中 L3、L4 资料，不会命中 L1/L2）。allowedLevels 为 null 表示不按等级过滤；
     * 为空列表表示没有任何可访问等级（直接返回空）。Milvus 等后端应把 level in [...] 下推到 scalar filter。
     */
    default List<Hit> searchByLevels(float[] queryVector, int limit, String typeId, String category,
                                     List<DataLevel> allowedLevels) {
        if (allowedLevels != null && allowedLevels.isEmpty()) {
            return new ArrayList<>();
        }
        if (allowedLevels == null) {
            return search(queryVector, limit, typeId, category, (DataLevel) null);
        }
        DataLevel clearance = DataLevel.highest(allowedLevels);
        if (clearance == null) {
            return new ArrayList<>();
        }
        List<Hit> hits = search(queryVector, limit, typeId, category, clearance);
        Set<DataLevel> allowed = new HashSet<>(allowedLevels);
        List<Hit> filtered = new ArrayList<>(hits.size());
        for (Hit h : hits) {
            if (h.chunk() != null && allowed.contains(DataLevel.fromStored(h.chunk().level()))) {
                filtered.add(h);
            }
        }
        return filtered;
    }

    /** 兼容旧调用：不过滤密级 */
    default List<Hit> search(float[] queryVector, int limit, String typeId, String category) {
        return search(queryVector, limit, typeId, category, null);
    }

    /** 兼容旧调用：仅按类型名称过滤，不过滤密级 */
    default List<Hit> search(float[] queryVector, int limit, String category) {
        return search(queryVector, limit, null, category, null);
    }

    /** 列出已入库切块（含元信息），可按 archiveId / typeId / category 过滤，null 表示不过滤 */
    List<KnowledgeChunk> list(String archiveId, String typeId, String category);

    /**
     * 按 chunkId 查单个切块（含完整 content 与全部元信息），不存在返回 null。
     * 默认实现遍历 list 匹配；Milvus 等后端应覆写为按主键精确查询。
     */
    default KnowledgeChunk findById(String chunkId) {
        if (chunkId == null || chunkId.isBlank()) {
            return null;
        }
        for (KnowledgeChunk c : list(null, null, null)) {
            if (chunkId.equals(c.chunkId())) {
                return c;
            }
        }
        return null;
    }

    /** 兼容旧调用：仅按 archiveId + 类型名称过滤 */
    default List<KnowledgeChunk> list(String archiveId, String category) {
        return list(archiveId, null, category);
    }

    /** 删除某篇文档（archive）下的全部切块，返回删除条数 */
    int deleteByArchiveId(String archiveId);

    /**
     * 修改某个知识类型下全部切块的资料等级（仅改 level 元数据，不重新向量化），
     * 返回该类型当前的切块总数（不存在返回 0）。知识类型改等级时调用，文档继承类型等级。
     */
    default int updateLevelByTypeId(String typeId, DataLevel level) {
        if (typeId == null || typeId.isBlank() || level == null) {
            return 0;
        }
        List<KnowledgeChunk> chunks = list(null, typeId, null);
        if (chunks.isEmpty()) {
            return 0;
        }
        List<KnowledgeChunk> changed = new ArrayList<>();
        for (KnowledgeChunk c : chunks) {
            if (!level.name().equals(DataLevel.fromStored(c.level()).name())) {
                changed.add(c.withLevel(level.name()));
            }
        }
        if (!changed.isEmpty()) {
            upsert(changed);
        }
        return chunks.size();
    }

    /** 删除某个知识类型下的全部切块，返回删除条数 */
    int deleteByTypeId(String typeId);

    /** 类型改名后同步切块上的 category 名称，返回更新条数 */
    int renameType(String typeId, String newName);

    int size();

    /**
     * 轻量统计：typeId -> [文档数(archive 去重), 切块数]。
     * 默认实现基于 list 遍历；Milvus 等后端应覆写为只查询 typeId/archiveId 两列，避免扫描内容字段。
     */
    default Map<String, int[]> typeStats() {
        Map<String, int[]> stats = new LinkedHashMap<>();
        Map<String, Set<String>> archives = new LinkedHashMap<>();
        for (KnowledgeChunk c : list(null, null, null)) {
            int[] s = stats.computeIfAbsent(c.typeId(), k -> new int[]{0, 0});
            s[1]++;
            if (archives.computeIfAbsent(c.typeId(), k -> new HashSet<>()).add(c.archiveId())) {
                s[0]++;
            }
        }
        return stats;
    }

    /** 当前向量库后端标识：milvus / memory（健康检查与配置回显用） */
    default String backend() {
        return "unknown";
    }

    record Hit(KnowledgeChunk chunk, double score) {}
}
