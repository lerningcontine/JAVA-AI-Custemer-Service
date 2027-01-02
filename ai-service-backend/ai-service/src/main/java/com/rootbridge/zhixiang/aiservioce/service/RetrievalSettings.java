package com.rootbridge.zhixiang.aiservioce.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 检索阈值运行期设置：可在「RAG 知识管理」中调整并持久化到 rag.data-dir/retrieval-settings.json。
 * 初始值取 rag.score-threshold，重启后自动恢复上次保存的值。
 * 阈值同时作用于向量相似度（未重排）与 rerank 重排得分，范围 [0, 1]。
 */
@Service
public class RetrievalSettings {

    private static final Logger log = LoggerFactory.getLogger(RetrievalSettings.class);
    private static final String FILE_NAME = "retrieval-settings.json";
    private static final double MIN = 0.0;
    private static final double MAX = 1.0;

    private final Path file;
    private final double defaultThreshold;
    private final ObjectMapper mapper = new ObjectMapper();
    private volatile double scoreThreshold;

    public RetrievalSettings(RagProperties rag) {
        this.defaultThreshold = normalize(rag.getScoreThreshold());
        this.file = resolveFile(rag.getDataDir());
        Double saved = load();
        this.scoreThreshold = saved == null ? defaultThreshold : saved;
        if (saved != null && Math.abs(saved - defaultThreshold) > 1e-9) {
            log.info("已加载检索阈值设置：scoreThreshold={}（配置默认 {}）", scoreThreshold, defaultThreshold);
        }
    }

    public double getScoreThreshold() {
        return scoreThreshold;
    }

    public double getDefaultThreshold() {
        return defaultThreshold;
    }

    /** 更新并落盘；非法值抛 400 */
    public synchronized double update(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value) || value < MIN || value > MAX) {
            throw new IllegalArgumentException("检索阈值必须在 0 ~ 1 之间");
        }
        double rounded = Math.round(value * 10000d) / 10000d;
        this.scoreThreshold = rounded;
        save(rounded);
        return rounded;
    }

    /** 校验并返回本次实际使用的阈值：override 为空时取全局设置 */
    public double resolve(Double override) {
        if (override == null) {
            return scoreThreshold;
        }
        if (Double.isNaN(override) || Double.isInfinite(override) || override < MIN || override > MAX) {
            throw new IllegalArgumentException("检索阈值必须在 0 ~ 1 之间");
        }
        return Math.round(override * 10000d) / 10000d;
    }

    /** 设置视图：当前阈值、默认值与允许范围 */
    public Map<String, Object> view() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("scoreThreshold", scoreThreshold);
        m.put("defaultScoreThreshold", defaultThreshold);
        m.put("min", MIN);
        m.put("max", MAX);
        return m;
    }

    /** 更新阈值并返回最新视图；缺参 / 非法值抛 IllegalArgumentException（400） */
    public synchronized Map<String, Object> updateView(Double value) {
        if (value == null) {
            throw new IllegalArgumentException("scoreThreshold 必填");
        }
        update(value);
        return view();
    }

    private static double normalize(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return 0.35d;
        }
        return Math.max(MIN, Math.min(MAX, v));
    }

    private static Path resolveFile(String dataDir) {
        if (dataDir == null || dataDir.isBlank()) {
            return null;
        }
        return Path.of(dataDir.trim()).resolve(FILE_NAME);
    }

    private Double load() {
        if (file == null || !Files.exists(file)) {
            return null;
        }
        try {
            Map<?, ?> m = mapper.readValue(Files.readString(file), Map.class);
            Object v = m.get("scoreThreshold");
            if (v instanceof Number n) {
                double d = n.doubleValue();
                if (d >= MIN && d <= MAX) {
                    return d;
                }
            }
        } catch (Exception e) {
            log.warn("读取检索阈值设置失败（{}），使用配置默认值：{}", file, e.getMessage());
        }
        return null;
    }

    private void save(double value) {
        if (file == null) {
            return;
        }
        try {
            Files.createDirectories(file.getParent());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("scoreThreshold", value);
            data.put("updatedAt", System.currentTimeMillis());
            Path tmp = file.resolveSibling(FILE_NAME + ".tmp");
            Files.writeString(tmp, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(data));
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailed) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            log.warn("保存检索阈值设置失败（{}）：{}", file, e.getMessage());
        }
    }
}
