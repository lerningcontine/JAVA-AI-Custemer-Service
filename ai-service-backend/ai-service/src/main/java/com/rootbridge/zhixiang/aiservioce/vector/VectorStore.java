package com.rootbridge.zhixiang.aiservioce.vector;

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
