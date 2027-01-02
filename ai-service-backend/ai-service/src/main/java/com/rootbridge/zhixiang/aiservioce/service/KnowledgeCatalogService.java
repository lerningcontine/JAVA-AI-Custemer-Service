package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeChunk;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeType;
import com.rootbridge.zhixiang.aiservioce.repository.TypeRepository;
import com.rootbridge.zhixiang.aiservioce.repository.VectorStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RAG 知识目录：知识类型的增删改查 + 类型下文档（archive）的归集统计。
 * 类型与切块的一致性（改名同步 category、删除级联切块）都在这里收口。
 */
@Service
public class KnowledgeCatalogService {

    private final TypeRepository types;
    private final VectorStore store;

    public KnowledgeCatalogService(TypeRepository types, VectorStore store) {
        this.types = types;
        this.store = store;
    }

    public List<KnowledgeType> listTypes() {
        return types.list();
    }

    public KnowledgeType requireType(String id) {
        return types.findById(id).orElseThrow(() -> new IllegalArgumentException("知识类型不存在：" + id));
    }

    public KnowledgeType requireTypeByName(String name) {
        String n = TypeRepository.normalizeName(name);
        return types.findByName(n)
                .orElseThrow(() -> new IllegalArgumentException("知识类型「" + n + "」不存在，请先在「RAG 知识管理」中创建"));
    }

    /** 按名称查找类型，不存在则自动创建（兼容旧版「按 category 上传」调用） */
    public synchronized KnowledgeType findOrCreateByName(String name) {
        String n = TypeRepository.normalizeName(name);
        return types.findByName(n).orElseGet(() -> types.create(n, "", false));
    }

    /** 类型列表 + 每类文档数 / 切块数统计 */
    public List<Map<String, Object>> typeViews() {
        Map<String, int[]> stats = typeStats();
        List<Map<String, Object>> out = new ArrayList<>();
        for (KnowledgeType t : types.list()) {
            out.add(typeView(t, stats.get(t.id())));
        }
        return out;
    }

    public Map<String, Object> typeView(String typeId) {
        return typeView(requireType(typeId), typeStats().get(typeId));
    }

    public KnowledgeType createType(String name, String description) {
        return createType(name, description, DataLevel.DEFAULT);
    }

    public KnowledgeType createType(String name, String description, DataLevel level) {
        return types.create(name, description, false, level == null ? DataLevel.DEFAULT : level);
    }

    /** 更新类型（保留现有资料等级）；改名时同步刷新其下切块的 category，避免检索按名称过滤失效 */
    public Map<String, Object> updateType(String id, String name, String description) {
        return updateType(id, name, description, null);
    }

    /**
     * 更新类型；改名时同步刷新其下切块的 category，避免检索按名称过滤失效。
     * level 为 null 表示不修改资料等级；修改等级时同步重写该类型下全部切块的 level 元数据
     * （不重新向量化，即时按新等级参与检索与访问控制）。
     */
    public Map<String, Object> updateType(String id, String name, String description, DataLevel level) {
        KnowledgeType before = requireType(id);
        KnowledgeType after = types.update(id, name, description, level);
        int renamed = 0;
        if (!before.name().equals(after.name())) {
            renamed = store.renameType(id, after.name());
        }
        boolean levelChanged = before.level() != after.level();
        int updatedChunks = 0;
        if (levelChanged) {
            updatedChunks = store.updateLevelByTypeId(id, after.level());
        }
        Map<String, Object> data = typeView(after, typeStats().get(id));
        data.put("renamedChunks", renamed);
        data.put("levelChanged", levelChanged);
        data.put("updatedChunks", updatedChunks);
        return data;
    }

    /** 删除类型并级联删除其下全部切块 */
    public Map<String, Object> deleteType(String id) {
        KnowledgeType t = requireType(id);
        int[] before = typeStats().getOrDefault(id, new int[]{0, 0});
        int removedChunks = store.deleteByTypeId(id);
        types.delete(id);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", id);
        data.put("name", t.name());
        data.put("removedArchives", before[0]);
        data.put("removedChunks", removedChunks);
        data.put("storeSize", store.size());
        return data;
    }

    /** 某类型下的文档列表（按 archiveId 聚合切块），按最后入库时间倒序 */
    public List<Map<String, Object>> archives(String typeId) {
        if (typeId != null && !typeId.isBlank()) {
            requireType(typeId);
        }
        List<KnowledgeChunk> all = store.list(null, typeId, null);
        Map<String, List<KnowledgeChunk>> grouped = new LinkedHashMap<>();
        for (KnowledgeChunk c : all) {
            grouped.computeIfAbsent(c.archiveId(), k -> new ArrayList<>()).add(c);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, List<KnowledgeChunk>> e : grouped.entrySet()) {
            List<KnowledgeChunk> cs = e.getValue();
            cs.sort(Comparator.comparingInt(KnowledgeChunk::index));
            KnowledgeChunk first = cs.get(0);
            int charCount = 0;
            long updatedAt = 0L;
            for (KnowledgeChunk c : cs) {
                charCount += c.content() == null ? 0 : c.content().length();
                updatedAt = Math.max(updatedAt, c.createdAt());
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("archiveId", e.getKey());
            m.put("title", first.title());
            m.put("typeId", first.typeId());
            m.put("category", first.category());
            m.put("level", first.level());
            m.put("levelLabel", com.rootbridge.zhixiang.aiservioce.model.DataLevel.fromStored(first.level()).label());
            m.put("remark", first.remark());
            m.put("fileType", first.fileType());
            m.put("strategy", first.strategy());
            m.put("chunkSize", first.chunkSize());
            m.put("chunkOverlap", first.chunkOverlap());
            m.put("chunkCount", cs.size());
            m.put("charCount", charCount);
            m.put("model", first.model());
            m.put("dimension", first.dimension());
            m.put("createdAt", updatedAt);
            out.add(m);
        }
        out.sort((a, b) -> Long.compare((Long) b.get("createdAt"), (Long) a.get("createdAt")));
        return out;
    }

    /** 类型下文档列表视图：{ typeId, total, archives } */
    public Map<String, Object> archivesPayload(String typeId) {
        List<Map<String, Object>> list = archives(typeId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("typeId", typeId);
        data.put("total", list.size());
        data.put("archives", list);
        return data;
    }

    /** 全局概览：类型数、文档数、切块数 */
    public Map<String, Object> overview() {
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, int[]> stats = typeStats();
        int docs = 0;
        for (int[] s : stats.values()) {
            docs += s[0];
        }
        m.put("typeCount", types.list().size());
        m.put("archiveCount", docs);
        m.put("chunkCount", store.size());
        return m;
    }

    /** typeId -> [文档数, 切块数]（由存储层轻量统计，避免拉取全部切块内容） */
    private Map<String, int[]> typeStats() {
        return store.typeStats();
    }

    /** 类型列表 + 全局概览：一次轻量统计得出每类文档数/切块数与总数，避免重复扫描 */
    public Map<String, Object> typesPayload() {
        Map<String, int[]> stats = store.typeStats();
        List<Map<String, Object>> views = new ArrayList<>();
        int docs = 0;
        int chunks = 0;
        for (int[] s : stats.values()) {
            docs += s[0];
            chunks += s[1];
        }
        List<KnowledgeType> allTypes = types.list();
        for (KnowledgeType t : allTypes) {
            views.add(typeView(t, stats.get(t.id())));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("typeCount", allTypes.size());
        data.put("archiveCount", docs);
        data.put("chunkCount", chunks);
        data.put("types", views);
        return data;
    }

    private static Map<String, Object> typeView(KnowledgeType t, int[] stat) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.id());
        m.put("name", t.name());
        m.put("description", t.description());
        m.put("builtin", t.builtin());
        m.put("createdAt", t.createdAt());
        m.put("level", t.level().name());
        m.put("levelLabel", t.level().label());
        m.put("docCount", stat == null ? 0 : stat[0]);
        m.put("chunkCount", stat == null ? 0 : stat[1]);
        return m;
    }
}
