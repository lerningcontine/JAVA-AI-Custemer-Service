package com.rootbridge.zhixiang.aiservioce;

import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeChunk;
import com.rootbridge.zhixiang.aiservioce.repository.MilvusVectorStore;
import com.rootbridge.zhixiang.aiservioce.repository.VectorStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MilvusVectorStore 集成测试：需要本机 Milvus（127.0.0.1:19530）可用，
 * 否则整类跳过（assumption）；使用独立临时集合，测试结束删除，不影响业务集合。
 */
class MilvusVectorStoreTests {

    private static MilvusVectorStore store;
    private static String collection;
    private static boolean ready;

    @BeforeAll
    static void setUp() {
        collection = "ai_knowledge_it_" + System.currentTimeMillis();
        RagProperties props = new RagProperties();
        RagProperties.Milvus m = props.getMilvus();
        m.setEnabled(true);
        m.setUri(System.getenv().getOrDefault("MILVUS_URI", "http://127.0.0.1:19530"));
        m.setCollection(collection);
        m.setDimension(4);
        m.setConnectRetries(2);
        m.setConnectRetryIntervalMs(300);
        try {
            store = new MilvusVectorStore(props);
            ready = true;
        } catch (RuntimeException e) {
            Assumptions.abort("Milvus 不可用，跳过集成测试：" + e.getMessage());
        }
    }

    @AfterAll
    static void tearDown() {
        if (store != null) {
            try {
                store.dropCollection();
            } catch (Exception ignored) {
                // ignore
            }
            store.close();
        }
    }

    private static void assume() {
        Assumptions.assumeTrue(ready, "Milvus 未就绪");
    }

    private static KnowledgeChunk chunk(String id, String archiveId, String typeId, String category,
                                        String level, String remark, int index, float[] vector) {
        return new KnowledgeChunk(id, archiveId, "测试文档.docx", typeId, category, level, remark, "docx",
                index, index * 10, index * 10 + 10, 10, "内容" + index, vector,
                "recursive_symbol", 120, 20, "bge-m3", 4, System.currentTimeMillis());
    }

    @Test
    void milvusRoundTripWithMetadataFiltersAndClearance() {
        assume();
        assertEquals("milvus", store.backend());
        assertEquals(0, store.size());

        float[] e1 = {1f, 0f, 0f, 0f};
        float[] e2 = {0f, 1f, 0f, 0f};
        List<KnowledgeChunk> data = List.of(
                chunk("a:0", "arch-a", "tp-1", "公司资料", "L1", "绝密备注", 0, e1),
                chunk("a:1", "arch-a", "tp-1", "公司资料", "L1", "绝密备注", 1, e2),
                chunk("b:0", "arch-b", "tp-1", "公司资料", "L4", "公开备注", 0, e1),
                chunk("c:0", "arch-c", "tp-2", "产品手册", "L2", "机密备注", 0, e2));
        store.upsert(data);
        assertEquals(4, store.size(), "upsert 后条数");

        // 幂等：同 chunkId 再写一次不增加条数，内容覆盖
        store.upsert(List.of(chunk("b:0", "arch-b", "tp-1", "公司资料", "L4", "公开备注v2", 0, e1)));
        assertEquals(4, store.size(), "同 chunkId 幂等覆盖");

        // 无过滤检索：query=e1 最相似 a:0 / b:0（COSINE=1）
        List<VectorStore.Hit> all = store.search(e1, 10, null, null, null);
        assertEquals(4, all.size());
        assertTrue(all.get(0).score() > 0.99, "COSINE 相似度应为 1 左右");
        assertTrue(all.get(0).chunk().content() != null && !all.get(0).chunk().content().isEmpty());

        // 类型过滤（下推 scalar filter）
        List<VectorStore.Hit> byType = store.search(e1, 10, "tp-2", null, null);
        assertEquals(1, byType.size());
        assertEquals("产品手册", byType.get(0).chunk().category());

        // 按类型名称过滤
        List<VectorStore.Hit> byCat = store.search(e1, 10, null, "公司资料", null);
        assertEquals(3, byCat.size());
        assertTrue(byCat.stream().allMatch(h -> "公司资料".equals(h.chunk().category())));

        // 密级过滤：clearance=L2 不可见 L1
        List<VectorStore.Hit> l2 = store.search(e1, 10, "tp-1", null, List.of(DataLevel.L2, DataLevel.L3, DataLevel.L4));
        assertEquals(1, l2.size(), "clearance=L2 应看不到 L1 的两块，只能看到 L4 那块");
        assertEquals("L4", l2.get(0).chunk().level());
        // clearance=L1 可见全部 L1/L4
        assertEquals(3, store.search(e1, 10, "tp-1", null, List.of(DataLevel.L1, DataLevel.L2, DataLevel.L3, DataLevel.L4)).size());
        // clearance=L4 看不到 L2
        assertEquals(0, store.search(e1, 10, "tp-2", null, List.of(DataLevel.L4)).size());

        // 列表 + 元信息还原
        List<KnowledgeChunk> listed = store.list("arch-a", null, null);
        assertEquals(2, listed.size());
        assertEquals(0, listed.get(0).index());
        assertEquals(1, listed.get(1).index());
        assertEquals("L1", listed.get(0).level());
        assertEquals("绝密备注", listed.get(0).remark());
        assertEquals(0, listed.get(0).start());
        assertEquals(10, listed.get(0).end());
        assertEquals("recursive_symbol", listed.get(0).strategy());
        assertEquals(120, listed.get(0).chunkSize());
        assertEquals(20, listed.get(0).chunkOverlap());

        // 类型改名级联（需回读向量并重新 upsert）
        int renamed = store.renameType("tp-1", "公司资料2026");
        assertEquals(3, renamed, "tp-1 下 3 个切块 category 同步");
        assertTrue(store.list(null, "tp-1", null).stream().allMatch(c -> "公司资料2026".equals(c.category())));
        // 改名后向量仍可正常检索
        assertEquals(1, store.search(e1, 10, null, "公司资料2026", List.of(DataLevel.L4)).size(),
                "改名后 category 过滤有效，且 L4 仅见 L4 块");

        // 删除文档
        assertEquals(2, store.deleteByArchiveId("arch-a"));
        assertEquals(2, store.size());
        assertEquals(0, store.deleteByArchiveId("arch-a"), "重复删除返回 0");

        // 删除类型级联
        assertEquals(1, store.deleteByTypeId("tp-2"));
        assertEquals(1, store.size());
        assertEquals(0, store.search(e1, 10, "tp-2", null, null).size());

        // 新建客户端验证已持久化在 Milvus（非进程内存）
        RagProperties again = new RagProperties();
        again.getMilvus().setEnabled(true);
        again.getMilvus().setCollection(collection);
        again.getMilvus().setDimension(4);
        again.getMilvus().setConnectRetries(1);
        MilvusVectorStore second = new MilvusVectorStore(again);
        try {
            assertEquals("公开备注v2", second.list("arch-b", null, null).get(0).remark());
            assertEquals(1, second.size());
        } finally {
            second.close();
        }
    }

    @Test
    void filterExpressionUsesScalarFieldsAndInListForClearance() {
        String f = MilvusVectorStore.buildFilter("arch-1", "tp-1", "公司资料", List.of(DataLevel.L2, DataLevel.L3, DataLevel.L4));
        assertTrue(f.contains("archiveId == \"arch-1\""));
        assertTrue(f.contains("typeId == \"tp-1\""));
        assertTrue(f.contains("category == \"公司资料\""));
        assertTrue(f.contains("level in [\"L2\", \"L3\", \"L4\"]"), "clearance=L2 允许 L2/L3/L4：" + f);
        assertFalse(f.contains("L1"), "clearance=L2 的过滤表达式不得出现 L1");

        assertEquals("", MilvusVectorStore.buildFilter(null, null, null, (List<DataLevel>) null));
        String escaped = MilvusVectorStore.buildFilter(null, "t\"p", null, (List<DataLevel>) null);
        assertTrue(escaped.contains("typeId == \"t\\\"p\""), "引号需转义：" + escaped);

        // 非连续等级集合：只允许 L1 与 L4，过滤表达式不得出现 L2/L3（不能按最高等级 L1 放大为 L1~L4）
        String nonContiguous = MilvusVectorStore.buildFilter(null, "tp-1", null,
                List.of(DataLevel.L1, DataLevel.L4));
        assertTrue(nonContiguous.contains("level in [\"L1\", \"L4\"]"), nonContiguous);
        assertFalse(nonContiguous.contains("L2") || nonContiguous.contains("L3"), nonContiguous);
        // 空集合 / 无权限范围：恒假条件，不返回任何结果
        String empty = MilvusVectorStore.buildFilter(null, null, null, List.of());
        assertTrue(empty.contains("level == \"\""), empty);
    }
}
