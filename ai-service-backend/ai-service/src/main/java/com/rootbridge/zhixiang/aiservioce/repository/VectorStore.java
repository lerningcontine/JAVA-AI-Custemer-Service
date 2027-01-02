package com.rootbridge.zhixiang.aiservioce.repository;

import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeChunk;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 向量存储抽象（策略接口）：默认使用进程内实现，可通过配置切换为 Milvus 实现，业务层无需改动。
 * 检索统一按「可访问等级集合」过滤（{@code allowedLevels}），不再暴露单值 clearance 语义。
 */
public interface VectorStore {

    /** 按 chunkId 幂等写入 */
    void upsert(List<KnowledgeChunk> chunks);

    /**
     * COSINE 检索。
     *
     * @param typeId        非空时按知识类型 ID 精确过滤
     * @param category      非空时按知识类型名称精确过滤
     * @param allowedLevels 可访问等级集合：null 表示不按等级过滤（内部检索测试）；
     *                      空集合表示没有任何可访问等级（直接返回空）；非空集合下推为 {@code level in [...]}
     */
    List<Hit> search(float[] queryVector, int limit, String typeId, String category, List<DataLevel> allowedLevels);

    /** 不限等级的检索（类型 ID / 名称过滤仍生效） */
    default List<Hit> search(float[] queryVector, int limit, String typeId, String category) {
        return search(queryVector, limit, typeId, category, null);
    }

    /** 仅按类型名称过滤、不限等级的检索 */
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
     * 默认实现基于 list + upsert；Milvus 等后端可覆写为带向量整行重写。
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

    record Hit(KnowledgeChunk chunk, double score) {
    }
}
