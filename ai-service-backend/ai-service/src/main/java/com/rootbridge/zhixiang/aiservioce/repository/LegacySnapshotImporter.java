package com.rootbridge.zhixiang.aiservioce.repository;

import com.rootbridge.zhixiang.aiservioce.model.KnowledgeChunk;

import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 一次性迁移：Milvus 集合为空且本地存在旧版内存快照（rag.data-dir/chunks.json）时，
 * 把旧切块（含向量、元信息、密级）原样导入 Milvus，避免切换存储后历史资料丢失。
 * 已有数据（store.size() > 0）时不做任何事。
 */
@Component
@ConditionalOnProperty(prefix = "rag.milvus", name = "enabled", havingValue = "true")
public class LegacySnapshotImporter implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LegacySnapshotImporter.class);

    private final VectorStore store;
    private final RagProperties props;

    public LegacySnapshotImporter(VectorStore store, RagProperties props) {
        this.store = store;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        String dir = props.getDataDir();
        if (dir == null || dir.isBlank()) {
            return;
        }
        Path file = Path.of(dir.trim()).resolve("chunks.json");
        if (!Files.exists(file)) {
            return;
        }
        int existing = store.size();
        if (existing > 0) {
            log.info("Milvus 集合已有 {} 个切块，跳过旧快照迁移（{}）", existing, file);
            return;
        }
        List<KnowledgeChunk> legacy = new InMemoryVectorStore(file).list(null, null, null);
        if (legacy.isEmpty()) {
            return;
        }
        store.upsert(legacy);
        log.info("已将旧版内存快照 {} 中的 {} 个切块（含向量与元信息）迁移到 Milvus，当前切块数={}",
                file, legacy.size(), store.size());
    }
}
