package com.rootbridge.zhixiang.aiservioce.vector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.service.EmbeddingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 向量库（COSINE）进程内实现，带 JSON 快照持久化（rag.data-dir/chunks.json）。
 * 向量以 Base64（小端 float32）紧凑存储；未配置 data-dir 时退化为纯内存。
 * 接口与 MilvusVectorStore 一致，正式大规模使用时可替换为 Milvus 实现。
 */
@Repository
@ConditionalOnProperty(prefix = "rag.milvus", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryVectorStore implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(InMemoryVectorStore.class);

    private final Map<String, KnowledgeChunk> store = new ConcurrentHashMap<>();
    private final Path dataFile;
    private final ObjectMapper mapper = new ObjectMapper();

    /** 纯内存（测试用） */
    public InMemoryVectorStore() {
        this.dataFile = null;
    }

    /** 指定快照文件（完整文件路径，测试/持久化用）；null 表示不持久化 */
    public InMemoryVectorStore(Path dataFile) {
        this.dataFile = dataFile;
        load();
    }

    @Autowired
    public InMemoryVectorStore(RagProperties props) {
        this(resolveFile(props));
    }

    private static Path resolveFile(RagProperties props) {
        String dir = props.getDataDir();
        if (dir == null || dir.isBlank()) {
            return null;
        }
        return Path.of(dir.trim()).resolve("chunks.json");
    }

    @Override
    public synchronized void upsert(List<KnowledgeChunk> chunks) {
        for (KnowledgeChunk c : chunks) {
            store.put(c.chunkId(), c);
        }
        save();
    }

    @Override
    public List<Hit> search(float[] queryVector, int limit, String typeId, String category, DataLevel clearance) {
        return searchByLevels(queryVector, limit, typeId, category, DataLevel.accessibleLevels(clearance));
    }

    @Override
    public List<Hit> searchByLevels(float[] queryVector, int limit, String typeId, String category,
                                    List<DataLevel> allowedLevels) {
        List<Hit> hits = new ArrayList<>();
        if (allowedLevels != null && allowedLevels.isEmpty()) {
            return hits;
        }
        for (KnowledgeChunk c : store.values()) {
            if (typeId != null && !typeId.isBlank() && !typeId.equals(c.typeId())) {
                continue;
            }
            if (category != null && !category.isBlank() && !category.equals(c.category())) {
                continue;
            }
            if (allowedLevels != null && !allowedLevels.contains(DataLevel.fromStored(c.level()))) {
                continue;
            }
            hits.add(new Hit(c, EmbeddingService.cosine(queryVector, c.vector())));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        return hits.size() <= limit ? hits : new ArrayList<>(hits.subList(0, limit));
    }

    @Override
    public List<KnowledgeChunk> list(String archiveId, String typeId, String category) {
        List<KnowledgeChunk> out = new ArrayList<>();
        for (KnowledgeChunk c : store.values()) {
            if (archiveId != null && !archiveId.isBlank() && !archiveId.equals(c.archiveId())) {
                continue;
            }
            if (typeId != null && !typeId.isBlank() && !typeId.equals(c.typeId())) {
                continue;
            }
            if (category != null && !category.isBlank() && !category.equals(c.category())) {
                continue;
            }
            out.add(c);
        }
        out.sort(Comparator.comparing(KnowledgeChunk::archiveId).thenComparingInt(KnowledgeChunk::index));
        return out;
    }

    @Override
    public synchronized int deleteByArchiveId(String archiveId) {
        int before = store.size();
        store.entrySet().removeIf(e -> archiveId.equals(e.getValue().archiveId()));
        int removed = before - store.size();
        if (removed > 0) {
            save();
        }
        return removed;
    }

    @Override
    public synchronized int deleteByTypeId(String typeId) {
        int before = store.size();
        store.entrySet().removeIf(e -> typeId.equals(e.getValue().typeId()));
        int removed = before - store.size();
        if (removed > 0) {
            save();
        }
        return removed;
    }

    @Override
    public synchronized int renameType(String typeId, String newName) {
        int updated = 0;
        for (KnowledgeChunk c : new ArrayList<>(store.values())) {
            if (typeId.equals(c.typeId()) && !newName.equals(c.category())) {
                store.put(c.chunkId(), c.withCategory(newName));
                updated++;
            }
        }
        if (updated > 0) {
            save();
        }
        return updated;
    }

    @Override
    public int size() {
        return store.size();
    }

    @Override
    public String backend() {
        return "memory";
    }

    // ================= 持久化 =================

    private boolean load() {
        if (dataFile == null || !Files.exists(dataFile)) {
            return false;
        }
        try {
            Snapshot snapshot = mapper.readValue(dataFile.toFile(), Snapshot.class);
            if (snapshot != null && snapshot.chunks() != null) {
                for (ChunkDto dto : snapshot.chunks()) {
                    if (dto == null || dto.chunkId() == null) {
                        continue;
                    }
                    KnowledgeChunk c = dto.toChunk();
                    if (c != null) {
                        store.put(c.chunkId(), c);
                    }
                }
            }
            log.info("已从 {} 恢复 {} 个向量切块", dataFile, store.size());
            return true;
        } catch (IOException | RuntimeException e) {
            log.warn("读取向量快照 {} 失败，将以空库启动：{}", dataFile, e.getMessage());
            return false;
        }
    }

    private synchronized void save() {
        if (dataFile == null) {
            return;
        }
        try {
            Path parent = dataFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            List<ChunkDto> list = new ArrayList<>(store.size());
            for (KnowledgeChunk c : store.values()) {
                list.add(ChunkDto.of(c));
            }
            list.sort(Comparator.comparing(ChunkDto::archiveId).thenComparingInt(ChunkDto::index));
            Path tmp = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
            mapper.writeValue(tmp.toFile(), new Snapshot(1, list));
            try {
                Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.warn("写入向量快照 {} 失败：{}", dataFile, e.getMessage());
        }
    }

    private record Snapshot(int version, List<ChunkDto> chunks) {}

    private record ChunkDto(
            String chunkId, String archiveId, String title, String typeId, String category, String level,
            String remark, String fileType, int index, Integer start, Integer end, Integer length,
            String content, String strategy, Integer chunkSize, Integer chunkOverlap, String model,
            int dimension, long createdAt, String vectorBase64) {

        static ChunkDto of(KnowledgeChunk c) {
            return new ChunkDto(c.chunkId(), c.archiveId(), c.title(), c.typeId(), c.category(), c.level(),
                    c.remark(), c.fileType(), c.index(), c.start(), c.end(), c.length(), c.content(),
                    c.strategy(), c.chunkSize(), c.chunkOverlap(), c.model(), c.dimension(), c.createdAt(),
                    encodeVector(c.vector()));
        }

        KnowledgeChunk toChunk() {
            float[] v = decodeVector(vectorBase64);
            if (v == null) {
                return null;
            }
            return new KnowledgeChunk(chunkId, archiveId, title, typeId, category,
                    DataLevel.fromStored(level).name(), remark == null ? "" : remark,
                    fileType, index, start, end, length, content, v, strategy, chunkSize, chunkOverlap,
                    model, dimension, createdAt);
        }
    }

    private static String encodeVector(float[] v) {
        if (v == null) {
            return "";
        }
        ByteBuffer bb = ByteBuffer.allocate(v.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float f : v) {
            bb.putFloat(f);
        }
        return Base64.getEncoder().encodeToString(bb.array());
    }

    private static float[] decodeVector(String base64) {
        if (base64 == null || base64.isEmpty()) {
            return null;
        }
        byte[] bytes = Base64.getDecoder().decode(base64);
        ByteBuffer bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] v = new float[bytes.length / 4];
        for (int i = 0; i < v.length; i++) {
            v[i] = bb.getFloat();
        }
        return v;
    }
}
