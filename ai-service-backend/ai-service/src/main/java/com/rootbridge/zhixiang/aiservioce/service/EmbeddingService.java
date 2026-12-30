package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.config.VllmProperties;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 把 8001 的 bge-m3 向量化能力工程化：分片、净化、长度预检、归一化、维度校验。
 * 不改动 VllmClient 已有的维度校验与 index 归位逻辑。
 */
@Service
public class EmbeddingService {

    private final VllmClient client;
    private final RagProperties rag;
    private final int expectedDimension;
    private final String model;

    public EmbeddingService(VllmClient client, VllmProperties properties, RagProperties rag) {
        this.client = client;
        this.rag = rag;
        this.expectedDimension = properties.getEmbed().getExpectedDimension();
        this.model = properties.getEmbed().getModel();
        if (expectedDimension != 1024) {
            throw new IllegalStateException("bge-m3 固定输出 1024 维，当前 expected-dimension=" + expectedDimension);
        }
    }

    public record EmbedResult(String model, int dimension, int count,
                              long elapsedMs, List<float[]> vectors, List<String> warnings) {}

    /** 批量向量化：返回顺序与输入严格一致；空串以零向量占位并告警 */
    public EmbedResult embed(List<String> texts) {
        long begin = System.currentTimeMillis();
        List<String> warnings = new ArrayList<>();
        if (texts == null || texts.isEmpty()) {
            return new EmbedResult(model, expectedDimension, 0, 0, List.of(), warnings);
        }

        List<Integer> validIdx = new ArrayList<>();
        List<String> validTexts = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            String t = texts.get(i);
            if (t == null || t.isBlank()) {
                warnings.add("第 " + i + " 条为空，已用零向量占位");
            } else {
                // 仅对超长风险文本做 /tokenize 预检，避免每个切块一次 HTTP 往返
                if (t.length() > rag.getMaxInputTokens()) {
                    int tokens = client.tokenize(t);
                    if (tokens > rag.getMaxInputTokens()) {
                        throw new IllegalArgumentException("第 " + i + " 条 " + tokens + " tokens 超过 "
                                + rag.getMaxInputTokens() + "，请先在切块页调小 chunkSize 再上传");
                    }
                }
                validIdx.add(i);
                validTexts.add(t);
            }
        }

        float[][] out = new float[texts.size()][];
        int size = Math.max(1, rag.getBatchSize());
        for (int from = 0; from < validTexts.size(); from += size) {
            int to = Math.min(from + size, validTexts.size());
            List<float[]> part = client.embed(validTexts.subList(from, to));
            if (part.size() != to - from) {
                throw new IllegalStateException("8001 返回条数不符：期望 " + (to - from) + "，实际 " + part.size());
            }
            for (int k = from; k < to; k++) {
                float[] v = part.get(k - from);
                if (v.length != expectedDimension) {
                    throw new IllegalStateException("向量维度不符：" + v.length + " != " + expectedDimension);
                }
                out[validIdx.get(k)] = rag.isNormalize() ? normalize(v) : v;
            }
        }
        for (int i = 0; i < out.length; i++) {
            if (out[i] == null) {
                out[i] = new float[expectedDimension];
            }
        }
        return new EmbedResult(model, expectedDimension, out.length,
                System.currentTimeMillis() - begin, List.of(out), warnings);
    }

    /** L2 归一化：归一化后 COSINE 相似度等价于点积 */
    public static float[] normalize(float[] v) {
        double sum = 0.0;
        for (float x : v) {
            sum += x * x;
        }
        double norm = Math.sqrt(sum);
        float[] r = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            r[i] = (float) (v[i] / norm);
        }
        return r;
    }

    public static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    public String model() {
        return model;
    }

    public int dimension() {
        return expectedDimension;
    }
}
