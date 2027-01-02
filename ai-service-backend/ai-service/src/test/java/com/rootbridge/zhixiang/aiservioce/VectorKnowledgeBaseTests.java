package com.rootbridge.zhixiang.aiservioce;

import com.rootbridge.zhixiang.aiservioce.service.EmbeddingService;
import com.rootbridge.zhixiang.aiservioce.service.KnowledgeCatalogService;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.repository.InMemoryTypeRepository;
import com.rootbridge.zhixiang.aiservioce.repository.InMemoryVectorStore;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeChunk;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeType;
import com.rootbridge.zhixiang.aiservioce.repository.TypeRepository;
import com.rootbridge.zhixiang.aiservioce.repository.VectorStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 向量知识库核心逻辑单测（不依赖 8001 / 网关 / 数据库） */
class VectorKnowledgeBaseTests {

    private static KnowledgeChunk chunk(String id, String archiveId, String typeId, String category,
                                        String remark, int index, float[] vector) {
        return chunk(id, archiveId, typeId, category, "L4", remark, index, vector);
    }

    private static KnowledgeChunk chunk(String id, String archiveId, String typeId, String category,
                                        String level, String remark, int index, float[] vector) {
        return new KnowledgeChunk(id, archiveId, "测试文档.docx", typeId, category, level, remark, "docx",
                index, index * 10, index * 10 + 10, 10, "内容" + index, vector,
                "recursive_symbol", 120, 20, "bge-m3", 1024, System.currentTimeMillis());
    }

    private static float[] unit(float x, float y) {
        return new float[]{x, y};
    }

    private static KnowledgeCatalogService catalog(TypeRepository repo, VectorStore store) {
        return new KnowledgeCatalogService(repo, store);
    }

    @Test
    void normalizeMakesUnitLengthAndCosineEqualsDotProduct() {
        float[] v = {3f, 4f};
        float[] n = EmbeddingService.normalize(v);
        assertEquals(1.0, Math.sqrt(n[0] * n[0] + n[1] * n[1]), 1e-6);
        float[] a = EmbeddingService.normalize(new float[]{1f, 2f});
        float[] b = EmbeddingService.normalize(new float[]{2f, 1f});
        double dot = a[0] * b[0] + a[1] * b[1];
        assertEquals(dot, EmbeddingService.cosine(a, b), 1e-6);
    }

    @Test
    void cosineOfIdenticalAndOrthogonalVectors() {
        float[] a = {1f, 0f};
        assertEquals(1.0, EmbeddingService.cosine(a, a), 1e-6);
        assertEquals(0.0, EmbeddingService.cosine(a, new float[]{0f, 1f}), 1e-6);
    }

    @Test
    void metadataContainsRequiredBusinessFields() {
        KnowledgeChunk c = chunk("a:0", "a", "tp-1", "公司资料", "首批入库", 0, unit(1, 0));
        Map<String, Object> meta = c.metadata();
        assertEquals("公司资料", meta.get("文件类型"));
        assertEquals("首批入库", meta.get("备注"));
        assertEquals("公司资料", meta.get("category"));
        assertEquals("tp-1", meta.get("typeId"));
        assertEquals("L4", meta.get("level"));
        assertEquals("公开", meta.get("levelLabel"));
        assertEquals("L4 · 公开", meta.get("资料等级"));
        assertEquals("首批入库", meta.get("remark"));
        assertEquals("a:0", meta.get("chunkId"));
        assertEquals(1024, meta.get("dimension"));
        assertFalse(meta.containsKey("vector"), "元信息不应包含向量，避免响应体过大");
    }

    @Test
    void upsertIsIdempotentByChunkId() {
        VectorStore store = new InMemoryVectorStore();
        store.upsert(List.of(chunk("a:0", "a", "tp-1", "军工", "", 0, unit(1, 0))));
        store.upsert(List.of(chunk("a:0", "a", "tp-1", "军工", "已更新备注", 0, unit(1, 0))));
        assertEquals(1, store.size());
        assertEquals("已更新备注", store.list("a", null).get(0).remark());
    }

    @Test
    void searchAndListFilterByCategoryAndTypeId() {
        VectorStore store = new InMemoryVectorStore();
        store.upsert(List.of(
                chunk("a:0", "a", "tp-1", "军工", "涉密", 0, unit(1, 0)),
                chunk("a:1", "a", "tp-2", "公司资料", "公开", 1, unit(0, 1)),
                chunk("b:0", "b", "tp-3", "个人资料", "私密", 0, unit(1, 0))));
        assertEquals(3, store.size());
        assertEquals(1, store.search(unit(1, 0), 10, "军工").size());
        assertEquals("a:0", store.search(unit(1, 0), 10, "军工").get(0).chunk().chunkId());
        assertEquals(2, store.list("a", null).size());
        assertEquals(1, store.list(null, "个人资料").size());
        assertEquals(3, store.search(unit(1, 0), 10, null).size());
        // 按 typeId 过滤
        assertEquals(1, store.search(unit(1, 0), 10, "tp-1", null).size());
        assertEquals(1, store.list(null, "tp-2", null).size());
    }

    @Test
    void searchOrdersByCosineDescending() {
        VectorStore store = new InMemoryVectorStore();
        store.upsert(List.of(
                chunk("a:0", "a", "tp-1", "军工", "", 0, unit(0, 1)),
                chunk("a:1", "a", "tp-1", "军工", "", 1, unit(1, 0))));
        List<VectorStore.Hit> hits = store.search(unit(1, 0), 10, null);
        assertEquals("a:1", hits.get(0).chunk().chunkId());
        assertTrue(hits.get(0).score() > hits.get(1).score());
    }

    @Test
    void deleteByArchiveIdRemovesOnlyThatArchive() {
        VectorStore store = new InMemoryVectorStore();
        store.upsert(List.of(
                chunk("a:0", "a", "tp-1", "军工", "", 0, unit(1, 0)),
                chunk("b:0", "b", "tp-1", "军工", "", 0, unit(1, 0))));
        assertEquals(1, store.deleteByArchiveId("a"));
        assertEquals(1, store.size());
        assertEquals("b", store.list(null, null).get(0).archiveId());
    }

    // ================= 资料密级 =================

    @Test
    void dataLevelDefaultsToL4AndOnlyAllowsNoMoreSensitiveLevels() {
        assertEquals(DataLevel.L4, DataLevel.DEFAULT);
        assertEquals(DataLevel.L4, DataLevel.parseOrDefault(null));
        assertEquals(DataLevel.L4, DataLevel.parseOrDefault(""));
        assertEquals(DataLevel.L4, DataLevel.parseOrDefault("l4"));
        assertEquals(DataLevel.L1, DataLevel.parseOrDefault("L1"));
        assertThrows(IllegalArgumentException.class, () -> DataLevel.parseOrDefault("L5"));
        assertThrows(IllegalArgumentException.class, () -> DataLevel.parseNullable("机密"));

        // L1 最高（绝密）→ L4 最低（公开）
        assertEquals(1, DataLevel.L1.rank());
        assertEquals("绝密", DataLevel.L1.label());
        assertEquals("公开", DataLevel.L4.label());

        // clearance=L2（机密）可访问 L2/L3/L4，不可访问 L1
        assertFalse(DataLevel.accessible(DataLevel.L2, DataLevel.L1));
        assertTrue(DataLevel.accessible(DataLevel.L2, DataLevel.L2));
        assertTrue(DataLevel.accessible(DataLevel.L2, DataLevel.L3));
        assertTrue(DataLevel.accessible(DataLevel.L2, DataLevel.L4));
        // clearance=L4（公开）仅可访问 L4
        assertFalse(DataLevel.accessible(DataLevel.L4, DataLevel.L3));
        assertTrue(DataLevel.accessible(DataLevel.L4, DataLevel.L4));
        // clearance=L1（绝密）可访问全部
        assertTrue(DataLevel.accessible(DataLevel.L1, DataLevel.L1));
        // 不传 clearance 表示不过滤
        assertTrue(DataLevel.accessible(null, DataLevel.L1));
    }

    @Test
    void searchFiltersChunksByLevelSet() {
        VectorStore store = new InMemoryVectorStore();
        store.upsert(List.of(
                chunk("s:0", "s", "tp-1", "军工", "L1", "绝密方案", 0, unit(1, 0)),
                chunk("s:1", "s", "tp-1", "军工", "L2", "机密方案", 1, unit(0.9f, 0.1f)),
                chunk("s:2", "s", "tp-1", "军工", "L4", "公开方案", 2, unit(0.8f, 0.2f))));
        // allowedLevels=null：不按等级过滤，全部可见
        assertEquals(3, store.search(unit(1, 0), 10, "tp-1", null, null).size());
        // 全部等级集合：全部可见
        assertEquals(3, store.search(unit(1, 0), 10, "tp-1", null,
                List.of(DataLevel.L1, DataLevel.L2, DataLevel.L3, DataLevel.L4)).size());
        // 仅 L2~L4：看不到 L1
        List<VectorStore.Hit> l2plus = store.search(unit(1, 0), 10, "tp-1", null,
                List.of(DataLevel.L2, DataLevel.L3, DataLevel.L4));
        assertEquals(2, l2plus.size());
        assertTrue(l2plus.stream().noneMatch(h -> "L1".equals(h.chunk().level())));
        // 仅 L4：只命中公开资料
        List<VectorStore.Hit> onlyL4 = store.search(unit(1, 0), 10, "tp-1", null, List.of(DataLevel.L4));
        assertEquals(1, onlyL4.size());
        assertEquals("L4", onlyL4.get(0).chunk().level());
        // 非连续集合：仅 L1 与 L4，不能按「最高等级 L1」放大而读到 L2
        List<VectorStore.Hit> nonContiguous = store.search(unit(1, 0), 10, "tp-1", null,
                List.of(DataLevel.L1, DataLevel.L4));
        assertEquals(2, nonContiguous.size());
        assertTrue(nonContiguous.stream().allMatch(h -> List.of("L1", "L4").contains(h.chunk().level())));
        // 空集合：没有任何可访问等级，直接返回空
        assertTrue(store.search(unit(1, 0), 10, "tp-1", null, List.of()).isEmpty());
        // 不传等级的 4 参调用不受等级限制
        assertEquals(3, store.search(unit(1, 0), 10, "tp-1", null).size());
    }

    // ================= 知识类型管理 =================

    @Test
    void typeRepositoryCreatesRejectsDuplicatesAndPersists(@TempDir Path tmp) {
        Path typesFile = tmp.resolve("types.json");
        InMemoryTypeRepository repo = new InMemoryTypeRepository(typesFile, List.of("军工", "个人资料", "公司资料"));
        assertEquals(3, repo.list().size());
        assertTrue(repo.list().stream().allMatch(KnowledgeType::builtin));

        KnowledgeType created = repo.create(" 合同模板 ", " 采购合同 ", false);
        assertEquals("合同模板", created.name());
        assertEquals("采购合同", created.description());
        assertFalse(created.builtin());

        assertThrows(IllegalArgumentException.class, () -> repo.create("合同模板", "", false));
        assertThrows(IllegalArgumentException.class, () -> repo.create("  ", "", false));
        assertThrows(IllegalArgumentException.class, () -> repo.create("超".repeat(31), "", false));

        // 重启后从快照恢复
        InMemoryTypeRepository reloaded = new InMemoryTypeRepository(typesFile, List.of("军工", "个人资料", "公司资料"));
        assertEquals(4, reloaded.list().size());
        assertTrue(reloaded.findByName("合同模板").isPresent());
        assertTrue(reloaded.findByName("合同模板").get().id().startsWith("tp-"));
    }

    @Test
    void typeRenameCascadesToChunksAndRejectsDuplicateName(@TempDir Path tmp) {
        InMemoryTypeRepository repo = new InMemoryTypeRepository(tmp.resolve("types.json"), List.of("公司资料", "军工"));
        InMemoryVectorStore store = new InMemoryVectorStore();
        KnowledgeType company = repo.findByName("公司资料").orElseThrow();
        store.upsert(List.of(chunk("a:0", "a", company.id(), "公司资料", "", 0, unit(1, 0))));
        KnowledgeCatalogService catalog = catalog(repo, store);

        Map<String, Object> updated = catalog.updateType(company.id(), "公开资料", "对外可公开");
        assertEquals("公开资料", updated.get("name"));
        assertEquals(1, updated.get("renamedChunks"));
        assertEquals("公开资料", store.list(null, company.id(), null).get(0).category());
        assertEquals(1, store.search(unit(1, 0), 10, "公开资料").size());
        assertEquals(0, store.search(unit(1, 0), 10, "公司资料").size());
        assertThrows(IllegalArgumentException.class, () -> catalog.updateType(company.id(), "军工", null));
    }

    @Test
    void catalogAggregatesArchivesAndDeleteTypeCascades(@TempDir Path tmp) {
        InMemoryTypeRepository repo = new InMemoryTypeRepository(tmp.resolve("types.json"), List.of("公司资料"));
        InMemoryVectorStore store = new InMemoryVectorStore();
        KnowledgeCatalogService catalog = catalog(repo, store);
        KnowledgeType docType = catalog.createType("产品手册", "对外产品资料");
        assertEquals(2, repo.list().size());

        store.upsert(List.of(
                chunk("a:0", "a", docType.id(), "产品手册", "V1", 0, unit(1, 0)),
                chunk("a:1", "a", docType.id(), "产品手册", "V1", 1, unit(0.5f, 0.5f)),
                chunk("b:0", "b", docType.id(), "产品手册", "V2", 0, unit(0, 1))));

        List<Map<String, Object>> archives = catalog.archives(docType.id());
        assertEquals(2, archives.size());
        Map<String, Object> a = archives.stream().filter(m -> "a".equals(m.get("archiveId"))).findFirst().orElseThrow();
        assertEquals(2, a.get("chunkCount"));
        assertEquals("产品手册", a.get("category"));
        assertEquals("L4", a.get("level"));
        assertEquals("公开", a.get("levelLabel"));
        assertEquals(6, a.get("charCount")); // "内容0" + "内容1" 各 3 字

        List<Map<String, Object>> views = catalog.typeViews();
        Map<String, Object> view = views.stream().filter(m -> docType.id().equals(m.get("id"))).findFirst().orElseThrow();
        assertEquals(2, view.get("docCount"));
        assertEquals(3, view.get("chunkCount"));

        // 删除类型 → 其下切块级联删除，其他类型的切块不受影响
        store.upsert(List.of(chunk("c:0", "c", "tp-other", "公司资料", "", 0, unit(1, 0))));
        Map<String, Object> removed = catalog.deleteType(docType.id());
        assertEquals(3, removed.get("removedChunks"));
        assertEquals(2, removed.get("removedArchives"));
        assertEquals(1, store.size());
        assertTrue(repo.findById(docType.id()).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> catalog.deleteType("tp-none"));
    }

    @Test
    void vectorStorePersistsVectorsAndRestoresOnReload(@TempDir Path tmp) {
        Path chunkFile = tmp.resolve("chunks.json");
        InMemoryVectorStore store = new InMemoryVectorStore(chunkFile);
        float[] original = {0.25f, -0.5f, 0.75f};
        store.upsert(List.of(chunk("a:0", "a", "tp-1", "公司资料", "L2", "备注", 0, original)));

        InMemoryVectorStore reloaded = new InMemoryVectorStore(chunkFile);
        assertEquals(1, reloaded.size());
        KnowledgeChunk c = reloaded.list("a", null).get(0);
        assertArrayEquals(original, c.vector(), 1e-6f);
        assertEquals("tp-1", c.typeId());
        assertEquals("L2", c.level());
        assertEquals("备注", c.remark());
        // 持久化恢复后的向量仍可检索
        assertEquals(1, reloaded.search(new float[]{0.25f, -0.5f, 0.75f}, 5, null).size());
    }
}
