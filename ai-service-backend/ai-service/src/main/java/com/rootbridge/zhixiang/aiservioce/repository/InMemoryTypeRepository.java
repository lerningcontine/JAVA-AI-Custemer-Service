package com.rootbridge.zhixiang.aiservioce.repository;

import com.rootbridge.zhixiang.aiservioce.model.KnowledgeType;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内知识类型仓储，带 JSON 文件快照（rag.data-dir/types.json）。
 * 未配置 data-dir 时纯内存；配置后重启可恢复，随每次变更原子落盘。
 */
@Repository
public class InMemoryTypeRepository implements TypeRepository {

    private static final Logger log = LoggerFactory.getLogger(InMemoryTypeRepository.class);

    private final Map<String, KnowledgeType> store = new ConcurrentHashMap<>();
    private final Path dataFile;
    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    public InMemoryTypeRepository(RagProperties props) {
        this(resolveFile(props), props.getCategories());
    }

    /** 供测试直接指定快照文件与初始内置类型；dataFile 为 null 表示不持久化 */
    public InMemoryTypeRepository(Path dataFile, List<String> seedNames) {
        this.dataFile = dataFile;
        if (!load()) {
            seed(seedNames);
            save();
        }
    }

    private static Path resolveFile(RagProperties props) {
        String dir = props.getDataDir();
        if (dir == null || dir.isBlank()) {
            return null;
        }
        return Path.of(dir.trim()).resolve("types.json");
    }

    @Override
    public List<KnowledgeType> list() {
        List<KnowledgeType> out = new ArrayList<>(store.values());
        out.sort(Comparator.comparingLong(KnowledgeType::createdAt).thenComparing(KnowledgeType::id));
        return out;
    }

    @Override
    public Optional<KnowledgeType> findById(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(store.get(id));
    }

    @Override
    public Optional<KnowledgeType> findByName(String name) {
        if (name == null) {
            return Optional.empty();
        }
        String target = name.trim();
        return store.values().stream().filter(t -> t.name().equals(target)).findFirst();
    }

    @Override
    public synchronized KnowledgeType create(String name, String description, boolean builtin,
                                             DataLevel level) {
        String n = TypeRepository.normalizeName(name);
        String d = TypeRepository.normalizeDescription(description);
        if (findByName(n).isPresent()) {
            throw new IllegalArgumentException("类型「" + n + "」已存在");
        }
        KnowledgeType t = new KnowledgeType("tp-" + UUID.randomUUID().toString().substring(0, 8),
                n, d, builtin, System.currentTimeMillis(), level == null ? DataLevel.DEFAULT : level);
        store.put(t.id(), t);
        save();
        return t;
    }

    @Override
    public synchronized KnowledgeType update(String id, String name, String description, DataLevel level) {
        KnowledgeType old = findById(id).orElseThrow(() -> new IllegalArgumentException("类型不存在：" + id));
        String n = name == null ? old.name() : TypeRepository.normalizeName(name);
        String d = description == null ? old.description() : TypeRepository.normalizeDescription(description);
        DataLevel lv = level == null ? old.level() : level;
        if (!n.equals(old.name())) {
            Optional<KnowledgeType> dup = findByName(n);
            if (dup.isPresent() && !dup.get().id().equals(id)) {
                throw new IllegalArgumentException("类型「" + n + "」已存在");
            }
        }
        KnowledgeType updated = new KnowledgeType(old.id(), n, d, old.builtin(), old.createdAt(), lv);
        store.put(id, updated);
        save();
        return updated;
    }

    @Override
    public synchronized void delete(String id) {
        if (store.remove(id) != null) {
            save();
        }
    }

    private void seed(List<String> names) {
        long base = System.currentTimeMillis();
        int i = 0;
        for (String raw : names == null ? List.<String>of() : names) {
            String n = raw == null ? "" : raw.trim();
            if (n.isEmpty() || findByName(n).isPresent()) {
                continue;
            }
            KnowledgeType t = new KnowledgeType(seedId(n), n, "内置知识类型", true, base + i++,
                    DataLevel.DEFAULT);
            store.put(t.id(), t);
        }
    }

    /** 内置类型使用确定性 ID，重启后保持不变 */
    private static String seedId(String name) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(name.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("tp-");
            for (int i = 0; i < 4; i++) {
                sb.append(String.format("%02x", d[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return "tp-" + Integer.toHexString(name.hashCode());
        }
    }

    private boolean load() {
        if (dataFile == null || !Files.exists(dataFile)) {
            return false;
        }
        try {
            List<KnowledgeType> loaded = mapper.readValue(dataFile.toFile(), new TypeReference<List<KnowledgeType>>() {});
            for (KnowledgeType t : loaded) {
                if (t != null && t.id() != null) {
                    store.put(t.id(), t);
                }
            }
            log.info("已从 {} 恢复 {} 个知识类型", dataFile, store.size());
            return true;
        } catch (IOException e) {
            log.warn("读取类型快照 {} 失败，将按空库启动：{}", dataFile, e.getMessage());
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
            Path tmp = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), list());
            try {
                Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.warn("写入类型快照 {} 失败：{}", dataFile, e.getMessage());
        }
    }
}
