package com.rootbridge.zhixiang.aiservioce.vector;

/**
 * 向量知识库中的一个切块及其完整元信息。
 * 业务元信息：typeId + category（所属知识类型：内置军工/个人资料/公司资料，或在 RAG 知识管理中自定义的类型）、
 * level（资料密级 L1~L4，L1 最高，默认 L4）、remark（备注）；
 * 其余为自动带上的溯源信息：来源文件、块序号/偏移、切片策略、模型与维度、入库时间。
 */
public record KnowledgeChunk(
        String chunkId,
        String archiveId,
        String title,
        String typeId,
        String category,
        String level,
        String remark,
        String fileType,
        int index,
        Integer start,
        Integer end,
        Integer length,
        String content,
        float[] vector,
        String strategy,
        Integer chunkSize,
        Integer chunkOverlap,
        String model,
        int dimension,
        long createdAt
) {
    /** 对外展示的元信息（不含向量，避免响应体过大） */
    public java.util.Map<String, Object> metadata() {
        DataLevel lv = DataLevel.fromStored(level);
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("chunkId", chunkId);
        m.put("archiveId", archiveId);
        m.put("title", title);
        m.put("typeId", typeId);
        m.put("文件类型", category);
        m.put("资料等级", lv.name() + " · " + lv.label());
        m.put("备注", remark);
        m.put("category", category);
        m.put("level", lv.name());
        m.put("levelLabel", lv.label());
        m.put("remark", remark);
        m.put("fileType", fileType);
        m.put("index", index);
        m.put("start", start);
        m.put("end", end);
        m.put("length", length);
        m.put("strategy", strategy);
        m.put("chunkSize", chunkSize);
        m.put("chunkOverlap", chunkOverlap);
        m.put("model", model);
        m.put("dimension", dimension);
        m.put("createdAt", createdAt);
        return m;
    }

    /** 基于旧记录重建（如类型改名时同步 category），向量与其余字段保持不变 */
    public KnowledgeChunk withCategory(String newCategory) {
        return new KnowledgeChunk(chunkId, archiveId, title, typeId, newCategory, level, remark, fileType,
                index, start, end, length, content, vector, strategy, chunkSize, chunkOverlap,
                model, dimension, createdAt);
    }

    /** 基于旧记录重建并替换资料等级（改密级时使用），向量与其余字段保持不变 */
    public KnowledgeChunk withLevel(String newLevel) {
        return new KnowledgeChunk(chunkId, archiveId, title, typeId, category, newLevel, remark, fileType,
                index, start, end, length, content, vector, strategy, chunkSize, chunkOverlap,
                model, dimension, createdAt);
    }
}
