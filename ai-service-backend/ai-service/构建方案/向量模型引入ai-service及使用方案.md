# 向量模型（8001 bge-m3）引入 ai-service 及使用方案

> 方案版本：V1.0（落地实操版）
> 编制日期：2026-12-28
> 目标模块：`ai-service-backend/ai-service`（端口 8022）
> 模型服务：`http://127.0.0.1:8001`，vLLM OpenAI 兼容接口，`BAAI/bge-m3`
>
> **与同目录《向量模型接入ai-service应用方案.md》的分工**：那份是架构、差距分析、分期与风险的评审稿；本篇只回答两个问题——**怎样引入**（依赖 / 配置 / 代码 / 路由 / 启动自检）和**怎样使用**（每种用法的请求、响应、Java 调用、端到端脚本）。本篇可直接作为实施手册逐条执行，不重复讨论选型与排期。

---

## 0. 一句话结论

**引入**：现有 `VllmProperties` + `VllmClient.embed()` 已经把 8001 的 HTTP 接好了，**零新增依赖**即可用；只需补 4 个类（服务层、向量存储、接口层、统一响应）、1 条网关路由、1 个前端 API 文件，用 `--spring.profiles.active=vllm` 启动即可。

**使用**：所有用法都建立在同一个 `/v1/embeddings` 上，共 5 类——文本转向量、相似度计算、语义检索（切块入库→检索）、重排/打分/Token 预检、RAG 问答；核心约束是**维度固定 1024、度量 COSINE、请求体禁止出现 `dimensions`、单次输入不超过 8192 token**。

---

## 1. 引入前必须确认的事实（本次逐条实测）

| 项 | 实测结果 | 对引入的影响 |
|---|---|---|
| 模型 | `/v1/models` → `id=bge-m3`，`max_model_len=8192` | 配置 `vllm.embed.model=bge-m3` |
| 向量化 | `POST /v1/embeddings`，入参 `{"model":"bge-m3","input":[...]}` → `data[i].embedding` | 维度 **1024**，`encoding_format=float`，`usage.prompt_tokens` 正常返回 |
| 批量 | `input` 为数组，一次可传多条（实测 2 条，15 tokens） | 服务层按 32 条分片即可，不必逐条调用 |
| 重排 | `POST /v1/rerank`：`{"model":"bge-m3","query":"请假天数","documents":[...]}` → `results[{index, relevance_score}]` | 「年假5天」**0.7418** > 「差旅报销标准」**0.5572**，可直接用于检索结果精排 |
| 其他能力 | `/v1/score`、`/tokenize`、`/pooling` 均可用 | `/tokenize` 用于入库前长度预检，`/v1/score` 用于成对打分 |
| **硬限制** | bge-m3 非 Matryoshka 模型，传 `dimensions` 立刻 400 | DTO 与客户端都不得暴露该字段（现有 `VllmClient` 已正确规避） |
| 现有代码 | `VllmClient.embed(List<String>) → List<float[]>` 已实现按 `index` 归位、1024 维校验；`VllmProperties` 已绑定 `vllm.embed.*`；`AiServiceApplication` 已 `@EnableConfigurationProperties(VllmProperties.class)` | **不需要重写 HTTP 客户端**，只做工程化封装 |
| 尚未具备 | 无 Controller、无 Service、无端口配置（默认会占 8080）、无网关路由、无向量存储 | 本篇 Step 1~6 补齐 |

验证命令（可原样执行）：

```bash
curl -s http://localhost:8001/v1/models | python3 -c "import sys,json;d=json.load(sys.stdin)['data'][0];print(d['id'],d['max_model_len'])"
# bge-m3 8192

curl -s -X POST http://localhost:8001/v1/embeddings -H 'Content-Type: application/json' \
  -d '{"model":"bge-m3","input":["年假有几天","差旅住宿费标准"]}' \
  | python3 -c "import sys,json;d=json.load(sys.stdin);print(len(d['data']),len(d['data'][0]['embedding']),d['usage'])"
# 2 1024 {'prompt_tokens': 15, ...}
```

---

## 2. 怎样引入：Step 1 ~ 6

### Step 1 — 依赖：零新增即可跑通

`ai-service/pom.xml` 当前只有 `spring-boot-starter-web`，其中已包含 `spring-web`（`RestClient`）与 `jackson-databind`，**`VllmClient` 所需依赖全部齐备**。以下为可选增强，按需添加（版本由父 `spring-boot-starter-parent:3.5.16` 管理）：

```xml
<!-- 可选：DTO 参数校验 -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-validation</artifactId>
</dependency>
<!-- 可选：/actuator/health 与指标 -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
```

> 不要引入 Spring AI：现有 `VllmClient` 足够，自动配置反而会与 8001/8000 两个自定义地址冲突。

### Step 2 — 配置：端口、profile、环境变量

当前 `application.yaml` 只有应用名，`server.port: 8022` 仅写在 `application-vllm.yaml` 里，**不加 profile 启动会占 8080**。把端口下沉到主配置，并显式声明激活 profile：

**`src/main/resources/application.yaml`**（替换现有 3 行）

```yaml
server:
  port: 8022

spring:
  application:
    name: ai-service
  profiles:
    active: ${SPRING_PROFILES_ACTIVE:vllm}
```

**`src/main/resources/application-vllm.yaml`**（在现有 `vllm.*` 后追加，不改动已有键）

```yaml
# 向量化使用参数（新增）
rag:
  batch-size: 32          # 单次 /v1/embeddings 的 input 条数
  top-k: 5                # 检索默认返回条数
  candidate-limit: 50     # 重排前候选数
  score-threshold: 0.35   # 低置信度兜底阈值
  max-input-tokens: 8192  # 与 vLLM max_model_len 一致
  normalize: true         # 落库前 L2 归一化，使 COSINE 等价于点积
```

**环境变量对照表**（`application-vllm.yaml` 已用 `${...}` 占位，无需改代码即可切环境）

| 变量 | 默认值 | 用途 |
|---|---|---|
| `VLLM_EMBED_BASE_URL` | `http://127.0.0.1:8001` | 向量服务地址 |
| `VLLM_EMBED_MODEL` | `bge-m3` | 须与 `/v1/models` 的 `id` 一致 |
| `VLLM_API_KEY` | 空 | 生产启用 vLLM 鉴权时填 |
| `VLLM_CHAT_BASE_URL` / `VLLM_CHAT_MODEL` | `http://127.0.0.1:8000` / `qwen3.5-4b` | 仅 RAG 问答用到 |
| `SPRING_PROFILES_ACTIVE` | `vllm` | 激活含 `vllm.*` / `rag.*` 的配置 |

**启动命令**

```bash
cd ai-service-backend
~/.m2/wrapper/dists/apache-maven-3.10.2/56124771/bin/mvn -pl ai-service -am clean package -DskipTests
java -jar ai-service/target/ai-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=vllm
```

### Step 3 — 代码：在已有 `VllmClient` 之上补 4 个类

包根沿用 `com.rootbridge.zhixiang.aiservioce`（现有拼写，不改名以免破坏已编译产物）。下面代码均可直接粘贴编译（Java 17 + Spring Boot 3.5.16，不依赖 Lombok）。

#### 3.1 扩展 `VllmClient`：补 `rerank()` / `tokenize()` / `score()`

在现有 `client/VllmClient.java` 中**追加**如下方法（复用已有的 `post(...)` 与 `embedClient`）：

```java
/** 重排：返回与 documents 顺序一致的 relevance_score */
public List<Double> rerank(String query, List<String> documents) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", properties.getEmbed().getModel());
    body.put("query", query);
    body.put("documents", documents);
    JsonNode data = post("/v1/rerank", body, embedClient).path("results");
    if (!data.isArray()) {
        throw new VllmException("vLLM 重排接口返回格式异常：缺少 results 数组");
    }
    double[] scores = new double[documents.size()];
    for (JsonNode item : data) {
        int index = item.path("index").asInt(-1);
        if (index >= 0 && index < scores.length) {
            scores[index] = item.path("relevance_score").asDouble(0.0);
        }
    }
    java.util.List<Double> result = new java.util.ArrayList<>(scores.length);
    for (double s : scores) { result.add(s); }
    return result;
}

/** Token 预检：返回 token 数，用于拦截超 8192 的输入 */
public int tokenize(String text) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", properties.getEmbed().getModel());
    body.put("input", text);
    JsonNode resp = post("/tokenize", body, embedClient);
    int count = resp.path("count").asInt(resp.path("token_ids").size());
    return Math.max(count, resp.path("token_ids").size());
}

/** 成对打分：/v1/score，用于调试语义相关性 */
public JsonNode score(String text1, List<String> text2) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", properties.getEmbed().getModel());
    body.put("text_1", text1);
    body.put("text_2", text2);
    return post("/v1/score", body, embedClient);
}
```

#### 3.2 `config/RagProperties.java`：绑定 `rag.*`

```java
package com.rootbridge.zhixiang.aiservioce.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "rag")
public class RagProperties {
    private int batchSize = 32;
    private int topK = 5;
    private int candidateLimit = 50;
    private double scoreThreshold = 0.35;
    private int maxInputTokens = 8192;
    private boolean normalize = true;

    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int v) { batchSize = v; }
    public int getTopK() { return topK; }
    public void setTopK(int v) { topK = v; }
    public int getCandidateLimit() { return candidateLimit; }
    public void setCandidateLimit(int v) { candidateLimit = v; }
    public double getScoreThreshold() { return scoreThreshold; }
    public void setScoreThreshold(double v) { scoreThreshold = v; }
    public int getMaxInputTokens() { return maxInputTokens; }
    public void setMaxInputTokens(int v) { maxInputTokens = v; }
    public boolean isNormalize() { return normalize; }
    public void setNormalize(boolean v) { normalize = v; }
}
```

启动类改为注册两个配置类：

```java
@EnableConfigurationProperties({VllmProperties.class, RagProperties.class})
```

#### 3.3 `service/EmbeddingService.java`：批量、净化、归一化、维度自检

```java
package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.config.VllmProperties;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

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
            throw new IllegalStateException("bge-m3 固定 1024 维，当前 expected-dimension=" + expectedDimension);
        }
    }

    public record EmbedResult(String model, int dimension, int count,
                              long elapsedMs, List<float[]> vectors, List<String> warnings) {}

    /** 批量向量化：返回顺序与输入严格一致；空串以零向量占位并告警 */
    public EmbedResult embed(List<String> texts) {
        long start = System.currentTimeMillis();
        List<String> warnings = new ArrayList<>();
        if (texts == null || texts.isEmpty()) {
            return new EmbedResult(model, expectedDimension, 0, 0, List.of(), warnings);
        }

        // 1) 净化：只把非空文本送去 8001，原位回填
        List<Integer> validIdx = new ArrayList<>();
        List<String> validTexts = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            String t = texts.get(i);
            if (t == null || t.isBlank()) {
                warnings.add("第 " + i + " 条为空，已用零向量占位");
            } else {
                validIdx.add(i);
                validTexts.add(t);
            }
        }

        // 2) Token 预检：超长明确拒绝，避免 vLLM 静默截断导致语义丢失
        for (int i = 0; i < validTexts.size(); i++) {
            int tokens = client.tokenize(validTexts.get(i));
            if (tokens > rag.getMaxInputTokens()) {
                warnings.add("原第 " + validIdx.get(i) + " 条 " + tokens + " tokens 超 "
                        + rag.getMaxInputTokens() + "，请先在 document-tool 缩小 chunkSize 再入库");
                throw new IllegalArgumentException("输入超长：" + tokens + " tokens > " + rag.getMaxInputTokens());
            }
        }

        // 3) 按 batch-size 分片调用 8001，失败隔离到片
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
                    throw new IllegalStateException("维度不符：" + v.length + " != " + expectedDimension);
                }
                out[validIdx.get(k)] = rag.isNormalize() ? normalize(v) : v;
            }
        }
        for (int i = 0; i < out.length; i++) {
            if (out[i] == null) { out[i] = new float[expectedDimension]; }
        }
        return new EmbedResult(model, expectedDimension, out.length,
                System.currentTimeMillis() - start, List.of(out), warnings);
    }

    /** L2 归一化：归一化后 COSINE 相似度 == 点积 */
    public static float[] normalize(float[] v) {
        double sum = 0.0;
        for (float x : v) { sum += x * x; }
        double norm = Math.sqrt(sum);
        float[] r = new float[v.length];
        for (int i = 0; i < v.length; i++) { r[i] = (float) (v[i] / norm); }
        return r;
    }

    /** COSINE（输入已归一化时等价于点积，仍保留完整公式以防外部传入未归一化向量） */
    public static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    public String model() { return model; }
    public int dimension() { return expectedDimension; }
}
```

#### 3.4 `vector/VectorStore.java` + `InMemoryVectorStore.java`：最小可运行存储

```java
package com.rootbridge.zhixiang.aiservioce.vector;

import java.util.List;
import java.util.Map;

public interface VectorStore {
    void upsert(List<ArchiveChunk> chunks);
    List<Hit> search(float[] queryVector, int topK);
    void deleteByArchiveId(String archiveId);
    int size();

    record ArchiveChunk(String chunkId, String archiveId, String title,
                        String titlePath, Integer pageNo, String content,
                        float[] vector, Map<String, Object> metadata) {}

    record Hit(ArchiveChunk chunk, double score) {}
}
```

```java
package com.rootbridge.zhixiang.aiservioce.vector;

import com.rootbridge.zhixiang.aiservioce.service.EmbeddingService;
import org.springframework.stereotype.Repository;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 开发期/集成测试用的内存向量库；接口与 Milvus 版一致，后续可无感替换 */
@Repository
public class InMemoryVectorStore implements VectorStore {

    private final Map<String, ArchiveChunk> store = new ConcurrentHashMap<>();

    @Override
    public void upsert(List<ArchiveChunk> chunks) {
        for (ArchiveChunk c : chunks) { store.put(c.chunkId(), c); }
    }

    @Override
    public List<Hit> search(float[] queryVector, int topK) {
        List<Hit> hits = new ArrayList<>();
        for (ArchiveChunk c : store.values()) {
            hits.add(new Hit(c, EmbeddingService.cosine(queryVector, c.vector())));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        return hits.size() <= topK ? hits : new ArrayList<>(hits.subList(0, topK));
    }

    @Override
    public void deleteByArchiveId(String archiveId) {
        store.entrySet().removeIf(e -> archiveId.equals(e.getValue().archiveId()));
    }

    @Override
    public int size() { return store.size(); }
}
```

#### 3.5 `api/ApiResponse.java` + `GlobalExceptionHandler.java` + `AiServiceController.java`

```java
package com.rootbridge.zhixiang.aiservioce.api;

public record ApiResponse<T>(int code, T data, String msg) {
    public static <T> ApiResponse<T> ok(T data) { return new ApiResponse<>(200, data, "ok"); }
    public static <T> ApiResponse<T> fail(int code, String msg) { return new ApiResponse<>(code, null, msg); }
}
```

```java
package com.rootbridge.zhixiang.aiservioce.api;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(IllegalArgumentException.class)
    public ApiResponse<Void> badRequest(IllegalArgumentException e) {
        return ApiResponse.fail(400, e.getMessage());
    }
    @ExceptionHandler(VllmClient.VllmException.class)
    public ApiResponse<Void> vllm(VllmClient.VllmException e) {
        return ApiResponse.fail(502, "向量模型服务异常：" + e.getMessage());
    }
    @ExceptionHandler(Exception.class)
    public ApiResponse<Void> other(Exception e) {
        return ApiResponse.fail(500, e.getMessage());
    }
}
```

```java
package com.rootbridge.zhixiang.aiservioce.api;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.service.EmbeddingService;
import com.rootbridge.zhixiang.aiservioce.vector.VectorStore;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api")
public class AiServiceController {

    private final EmbeddingService embedding;
    private final VllmClient vllm;
    private final VectorStore store;
    private final RagProperties rag;

    public AiServiceController(EmbeddingService embedding, VllmClient vllm,
                               VectorStore store, RagProperties rag) {
        this.embedding = embedding; this.vllm = vllm; this.store = store; this.rag = rag;
    }

    /** 用法一：文本 → 向量 */
    @PostMapping("/embed")
    public ApiResponse<EmbeddingService.EmbedResult> embed(@RequestBody Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        List<String> texts = (List<String>) body.get("texts");
        return ApiResponse.ok(embedding.embed(texts));
    }

    /** 用法二：两条文本的余弦相似度 */
    @PostMapping("/embed/similarity")
    public ApiResponse<Map<String, Object>> similarity(@RequestBody Map<String, Object> body) {
        String a = String.valueOf(body.get("textA"));
        String b = String.valueOf(body.get("textB"));
        EmbeddingService.EmbedResult r = embedding.embed(List.of(a, b));
        double score = EmbeddingService.cosine(r.vectors().get(0), r.vectors().get(1));
        return ApiResponse.ok(Map.of("textA", a, "textB", b,
                "cosine", score, "dimension", r.dimension(), "model", r.model()));
    }

    /** 用法三-A：切块向量化入库（直接吃 document-tool 的 chunks 结构） */
    @PostMapping("/knowledge/index")
    public ApiResponse<Map<String, Object>> index(@RequestBody Map<String, Object> body) {
        String archiveId = String.valueOf(body.get("archiveId"));
        String title = String.valueOf(body.getOrDefault("title", archiveId));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> chunks = (List<Map<String, Object>>) body.get("chunks");
        if (chunks == null || chunks.isEmpty()) {
            throw new IllegalArgumentException("chunks 不能为空");
        }
        List<String> texts = new ArrayList<>();
        for (Map<String, Object> c : chunks) { texts.add(String.valueOf(c.get("text"))); }
        EmbeddingService.EmbedResult r = embedding.embed(texts);

        List<VectorStore.ArchiveChunk> records = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            Map<String, Object> c = chunks.get(i);
            String chunkId = archiveId + ":" + c.getOrDefault("index", i);
            records.add(new VectorStore.ArchiveChunk(chunkId, archiveId, title,
                    String.valueOf(c.getOrDefault("titlePath", "")),
                    c.get("pageNo") == null ? null : ((Number) c.get("pageNo")).intValue(),
                    texts.get(i), r.vectors().get(i),
                    Map.of("strategy", String.valueOf(c.getOrDefault("strategy", "unknown")),
                           "chunkSize", String.valueOf(c.getOrDefault("chunkSize", "")))));
        }
        store.upsert(records);   // chunkId 幂等，重复调用覆盖不重复写
        return ApiResponse.ok(Map.of("archiveId", archiveId, "indexed", records.size(),
                "dimension", r.dimension(), "elapsedMs", r.elapsedMs(),
                "warnings", r.warnings(), "storeSize", store.size()));
    }

    /** 用法三-B：语义检索（问题向量化 → COSINE 排序 → 可选重排） */
    @PostMapping("/knowledge/search")
    public ApiResponse<Map<String, Object>> search(@RequestBody Map<String, Object> body) {
        String question = String.valueOf(body.get("question"));
        int topK = body.get("topK") == null ? rag.getTopK() : ((Number) body.get("topK")).intValue();
        boolean rerank = Boolean.parseBoolean(String.valueOf(body.getOrDefault("rerank", "true")));
        float[] qv = embedding.embed(List.of(question)).vectors().get(0);

        List<VectorStore.Hit> hits = store.search(qv, Math.max(topK, rag.getCandidateLimit()));
        if (rerank && !hits.isEmpty()) {
            List<String> docs = new ArrayList<>();
            for (VectorStore.Hit h : hits) { docs.add(h.chunk().content()); }
            List<Double> scores = vllm.rerank(question, docs);
            List<Map<String, Object>> merged = new ArrayList<>();
            for (int i = 0; i < hits.size(); i++) {
                merged.add(Map.of("hit", hits.get(i), "rerankScore", scores.get(i)));
            }
            merged.sort((x, y) -> Double.compare((Double) y.get("rerankScore"), (Double) x.get("rerankScore")));
            hits = new ArrayList<>();
            for (int i = 0; i < Math.min(topK, merged.size()); i++) {
                Map<String, Object> m = merged.get(i);
                VectorStore.Hit h = (VectorStore.Hit) m.get("hit");
                hits.add(new VectorStore.Hit(h.chunk(), (Double) m.get("rerankScore")));
            }
        }
        List<Map<String, Object>> results = new ArrayList<>();
        for (VectorStore.Hit h : hits) {
            if (h.score() < rag.getScoreThreshold()) { continue; }
            VectorStore.ArchiveChunk c = h.chunk();
            results.add(Map.of("chunkId", c.chunkId(), "archiveId", c.archiveId(),
                    "title", c.title(), "titlePath", c.titlePath(),
                    "content", c.content(), "score", h.score()));
        }
        return ApiResponse.ok(Map.of("question", question, "topK", topK,
                "degraded", false, "results", results,
                "fallback", results.isEmpty() ? "未检索到满足阈值的资料片段" : ""));
    }

    /** 用法四：重排调试 */
    @PostMapping("/rerank")
    public ApiResponse<Map<String, Object>> rerank(@RequestBody Map<String, Object> body) {
        String query = String.valueOf(body.get("query"));
        @SuppressWarnings("unchecked")
        List<String> docs = (List<String>) body.get("documents");
        List<Double> scores = vllm.rerank(query, docs);
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < docs.size(); i++) {
            items.add(Map.of("index", i, "document", docs.get(i), "relevanceScore", scores.get(i)));
        }
        items.sort((x, y) -> Double.compare((Double) y.get("relevanceScore"),
                                            (Double) x.get("relevanceScore")));
        return ApiResponse.ok(Map.of("model", embedding.model(), "results", items));
    }

    @DeleteMapping("/knowledge/archive/{archiveId}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String archiveId) {
        store.deleteByArchiveId(archiveId);
        return ApiResponse.ok(Map.of("archiveId", archiveId, "storeSize", store.size()));
    }

    /** 连通性与维度自检：启动后第一件事就调它 */
    @GetMapping("/health")
    public ApiResponse<Map<String, Object>> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "UP");
        m.put("service", "ai-service");
        m.put("model", embedding.model());
        m.put("dimension", embedding.dimension());
        m.put("storeSize", store.size());
        try {
            EmbeddingService.EmbedResult probe = embedding.embed(List.of("连通性自检"));
            m.put("embedProbe", probe.vectors().get(0).length == 1024 ? "OK" : "DIM_MISMATCH");
            m.put("embedLatencyMs", probe.elapsedMs());
        } catch (Exception e) {
            m.put("embedProbe", "FAIL: " + e.getMessage());
        }
        return ApiResponse.ok(m);
    }

    @GetMapping("/config")
    public ApiResponse<Map<String, Object>> config() {
        return ApiResponse.ok(Map.of("model", embedding.model(), "dimension", embedding.dimension(),
                "batchSize", rag.getBatchSize(), "topK", rag.getTopK(),
                "candidateLimit", rag.getCandidateLimit(), "scoreThreshold", rag.getScoreThreshold(),
                "maxInputTokens", rag.getMaxInputTokens(), "normalize", rag.isNormalize()));
    }
}
```

> 生产环境请把 `/api/embed`、`/api/rerank`、`/api/config`、`/api/knowledge/index` 加管理员角色守卫，参照 `document-tool` 的 `AdminRoleFilter`（向 `user-permissions` 的 `/system_front/menus` 实时核验 `ROLE_ADMIN`/`ROLE_MANAGER`）。

### Step 4 — 网关路由

`service-gateway/src/main/resources/application.yaml`，在 `/user-serv/**` 泛匹配**之前**插入（顺序必须是 `document_tool` → `ai_service` → `user_permissions`）：

```yaml
          - id: ai_service
            uri: http://localhost:8022
            predicates:
              - Path=/user-serv/ai-serv/**
            filters:
              - StripPrefix=2
```

路径换算：`/user-serv/ai-serv/api/embed` → StripPrefix=2 → `http://localhost:8022/api/embed`。网关自动完成 JWT 验签 + Redis 会话白名单 + `X-User-Id` 注入。

### Step 5 — 前端接入

新增 `ai-service-frontend/src/api/aiService.js`（**Vite 代理无需改动**，现有 `/api` → `/user-serv` 重写已通用）：

```javascript
import request from '@/utils/request'

// 向量模型能力：/api/ai-serv/api/xxx -> Vite 重写 /user-serv/ai-serv/api/xxx
// -> 网关 StripPrefix=2 -> http://localhost:8022/api/xxx
const BASE = '/ai-serv/api'

export const vectorApi = {
  embed(texts)            { return request.post(`${BASE}/embed`, { texts }) },
  similarity(textA, textB){ return request.post(`${BASE}/embed/similarity`, { textA, textB }) },
  index(payload)          { return request.post(`${BASE}/knowledge/index`, payload, { timeout: 180000 }) },
  search(payload)         { return request.post(`${BASE}/knowledge/search`, payload) },
  rerank(query, documents){ return request.post(`${BASE}/rerank`, { query, documents }) },
  health()                { return request.get(`${BASE}/health`) },
  config()                { return request.get(`${BASE}/config`) }
}
```

> 现有 `ai.js` 的 `chat()` 仍指向 `/ai/chat`（无后端承接）；RAG 问答落地时把它改为 `/ai-serv/api/chat`。

### Step 6 — 启动与自检

启动顺序：MySQL(3308) → Redis(6379) → `user-permissions`(8010) → `service-gateway`(9080) → vLLM 8001（已运行）→ `ai-service`(8022) → 前端(5173)。

```bash
# 1) 模型服务自检
curl -s http://localhost:8001/v1/models | python3 -c "import sys,json;print(json.load(sys.stdin)['data'][0]['id'])"

# 2) 服务自检（直连）
curl -s http://localhost:8022/api/health
# 期望：{"code":200,"data":{"status":"UP","model":"bge-m3","dimension":1024,"embedProbe":"OK",...},"msg":"ok"}

# 3) 经网关自检（带管理员 JWT）
curl -s -H "Authorization: Bearer $TOKEN" http://localhost:9080/user-serv/ai-serv/api/health

# 4) 首次向量化
curl -s -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -X POST http://localhost:9080/user-serv/ai-serv/api/embed \
  -d '{"texts":["年假有几天","差旅住宿费标准"]}' \
  | python3 -c "import sys,json;d=json.load(sys.stdin)['data'];print(d['model'],d['dimension'],d['count'],d['elapsedMs'])"
# 期望：bge-m3 1024 2 <耗时ms>
```

`embedProbe=OK` 即代表**引入完成**：配置生效、8001 可达、1024 维校验通过。

---

## 3. 怎样使用：5 类用法

### 3.1 用法一：文本 → 向量（一切能力的基础）

**接口**：`POST /api/embed`，入参 `{"texts":[...]}`。

```bash
curl -s -X POST http://localhost:8022/api/embed -H 'Content-Type: application/json' \
  -d '{"texts":["带薪年休假满1年不满10年为5天","差旅住宿费报销标准"]}' \
  | python3 -c "import sys,json;d=json.load(sys.stdin)['data'];print(d['model'],d['dimension'],d['count'],len(d['vectors'][0]))"
# bge-m3 1024 2 1024
```

**Java 调用**（任意 Service 中注入即可）：

```java
@Autowired private EmbeddingService embedding;

List<float[]> vectors = embedding.embed(List.of("年假有几天", "差旅报销标准")).vectors();
double sim = EmbeddingService.cosine(vectors.get(0), vectors.get(1));
```

**参数与坑**

| 项 | 说明 |
|---|---|
| `input` 数组 | 服务层按 `rag.batch-size=32` 分片；单次过大容易触发 8001 超时（读超时 60s） |
| 维度 | 恒 1024；`VllmClient` 与 `EmbeddingService` 双重校验，不符直接抛异常 |
| `dimensions` | **禁止出现**；传了 400。DTO 层不暴露该字段 |
| 顺序 | `VllmClient` 按 `data[i].index` 归位，服务层再按原下标回填，保证严格一致 |
| 空串/空白 | 不送 8001，以 1024 维零向量占位并在 `warnings` 中标注 |
| 超长 | `/tokenize` 预检，超 8192 token 直接 400 并提示去 `document-tool` 缩小 `chunkSize` |
| 归一化 | `rag.normalize=true` 时落库前 L2 归一化，此后 COSINE == 点积 |

### 3.2 用法二：相似度计算

公式 `cos(a,b) = a·b / (|a|·|b|)`，归一化后 `= a·b`，值域 `[-1,1]`，越接近 1 语义越近。

```bash
curl -s -X POST http://localhost:8022/api/embed/similarity -H 'Content-Type: application/json' \
  -d '{"textA":"年假有几天","textB":"带薪年休假天数规定"}'
# {"code":200,"data":{"cosine":0.8x,...,"dimension":1024,"model":"bge-m3"},"msg":"ok"}
```

用途：资料去重（相似度 > 0.95 判为重复切片）、问答意图匹配、切块质量评估（相邻块相似度异常低说明切坏了）。

### 3.3 用法三：语义检索（最重要，串起 `document-tool`）

**数据流**：`document-tool` 切块 → 每块 `content` 调 8001 → 带向量存入 `VectorStore` → 问题同样向量化 → COSINE 排序 → 8001 `/v1/rerank` 精排 → 返回带引用的片段。

**端到端脚本**（先用 `document-tool` 切一份真实文档，再把它的 `chunks` 直接喂给入库接口）：

```bash
# 1) 用 document-tool 提取并递归切块（真实样本：公司信息介绍.docx，5448 字）
curl -s -H "Authorization: Bearer $TOKEN" \
  -F "file=@../company-information/公司信息介绍.docx" \
  -F "mode=extract_and_chunk" -F "strategy=recursive_symbol" \
  -F "chunkSize=120" -F "chunkOverlap=20" \
  http://localhost:9080/user-serv/doc-tool/api/extract > /tmp/extract.json

python3 -c "import json;d=json.load(open('/tmp/extract.json'))['data'];print('chunks=',len(d['chunks']),'strategy=',d.get('strategy'))"
# chunks= 65 strategy= recursive_symbol （换 overlap_window 为 55 块）

# 2) 拼装入库请求并调用 /api/knowledge/index（内部按 32 条分片调 8001）
python3 - <<'PY'
import json, urllib.request
d = json.load(open('/tmp/extract.json'))['data']
payload = {"archiveId":"doc-company-intro-001","title":d.get("fileName","公司信息介绍"),
           "chunks":[{"index":c["index"],"text":c["text"],
                      "titlePath":d.get("fileName",""),"pageNo":None,
                      "strategy":d.get("strategy",""),"chunkSize":d.get("chunkSize","")}
                     for c in d["chunks"]]}
req = urllib.request.Request("http://localhost:8022/api/knowledge/index",
    data=json.dumps(payload).encode(), headers={"Content-Type":"application/json"})
print(json.load(urllib.request.urlopen(req, timeout=180))["data"])
PY
# {'archiveId': 'doc-company-intro-001', 'indexed': 65, 'dimension': 1024, 'elapsedMs': ..., 'storeSize': 65}

# 3) 检索
curl -s -X POST http://localhost:8022/api/knowledge/search -H 'Content-Type: application/json' \
  -d '{"question":"公司的年假和请假是怎么规定的","topK":5,"rerank":true}' \
  | python3 -c "import sys,json;d=json.load(sys.stdin)['data'];[print(round(r['score'],4), r['title'], r['content'][:60]) for r in d['results']]"
```

**关键点**

- 入库幂等键为 `archiveId:index`，重复调用覆盖而不重复写，也不重复消耗 8001 算力。
- `rerank=true` 时先取 `candidate-limit=50` 个 COSINE 候选，再交 `/v1/rerank` 精排取 TopK；实测 bge-m3 对「请假天数」能准确把「年假5天」排到「差旅报销标准」之前。
- `score < rag.score-threshold(0.35)` 的片段丢弃，全部低于阈值时返回 `fallback` 文案，不硬凑答案。
- `warnings` 中含「需先 OCR」的切片**不要入库**（扫描件/图片型 PDF 提取不到有效文本）。
- 当前 `InMemoryVectorStore` 重启即失效、单实例；正式使用按《应用方案》4.3 换 `MilvusVectorStore`，业务代码不用改（接口一致），并在 `search` 时把权限条件**下推到 Milvus `filter`**。

### 3.4 用法四：重排 / 打分 / Token 预检

| 8001 端点 | 封装方法 | 什么时候用 |
|---|---|---|
| `/v1/rerank` | `vllm.rerank(query, documents)` / `POST /api/rerank` | 检索后精排；同一模型兼任 reranker，无需另部署 |
| `/tokenize` | `vllm.tokenize(text)` | 入库前长度预检；统计切块 token 分布、调 `chunkSize` |
| `/v1/score` | `vllm.score(text1, text2)` | 调试两两语义相关性、评估阈值 |
| `/pooling` | 直接调用 | 排查 pooling 输出异常 |

```bash
curl -s -X POST http://localhost:8022/api/rerank -H 'Content-Type: application/json' \
  -d '{"query":"请假天数","documents":["年假5天","差旅报销标准"]}'
# results 按 relevanceScore 降序：0.7418（年假5天）> 0.5572（差旅报销标准）
```

### 3.5 用法五：RAG 问答

在用法三基础上加一层生成（8000 的 chat 模型）：

1. 检索得到 TopK 片段，编号 `[1]..[K]`，每段附资料名 / 密级 / 版本 / 章节或页码。
2. 组装 prompt：`系统提示(只依据给定片段回答、必须标注来源编号、区分事实与推断)` + 编号片段 + 用户问题。
3. 调 `VllmClient.chat(systemPrompt, userPrompt)` → 8000 `/v1/chat/completions`，回答附 `citations[]`。
4. **降级**：8000 未启动/超时 → 只返回检索片段并置 `degraded=true`，不伪造生成内容；8001 不可用 → 检索接口 503（失败关闭，不返回越权数据）。

```java
// RagChatService 核心片段
List<Map<String,Object>> hits = /* /api/knowledge/search 的 results */;
StringBuilder ctx = new StringBuilder();
for (int i = 0; i < hits.size(); i++) {
    ctx.append("[").append(i + 1).append("] ")
       .append(hits.get(i).get("title")).append("：")
       .append(hits.get(i).get("content")).append("\n");
}
String system = "只依据给定资料片段回答，必须标注来源编号，区分事实与推断；资料未覆盖时明确说明无法回答。";
String answer = vllm.chat(system, ctx + "\n问题：" + question);
```

> 前端 `ai.js` 的 `chat()` 改指 `/ai-serv/api/chat` 后，AI 对话页即可用；8000 当前未运行，可先用「仅检索」模式验证链路。

### 3.6 用法速查表

| 业务动作 | 调 ai-service | 内部调 8001 | 输出 |
|---|---|---|---|
| 看一段文本被表示成什么 | `POST /api/embed` | `/v1/embeddings` | 1024 维 float 数组 |
| 判断两段话是否同义 / 去重 | `POST /api/embed/similarity` | `/v1/embeddings` ×2 | cosine 分数 |
| 把公司资料变成可检索知识 | `POST /api/knowledge/index` | `/tokenize` + `/v1/embeddings`（分片） | 入库块数、耗时 |
| 客服提问找依据 | `POST /api/knowledge/search` | `/v1/embeddings` + `/v1/rerank` | 带分数与引用的片段 |
| 给检索结果排个更准的序 | `POST /api/rerank` | `/v1/rerank` | `relevanceScore` 降序 |
| 生成带出处的回答 | `POST /api/chat`（P2） | 上面全部 + 8000 `/v1/chat/completions` | 回答 + `citations[]` |
| 上线自检 / 排障 | `GET /api/health`、`/api/config` | `/v1/embeddings` 探针 | 模型、维度、延迟 |

---

## 4. 从 0 到可用的操作清单（照做即可）

1. 确认 8001 在跑：`curl -s http://localhost:8001/v1/models`。
2. `application.yaml` 补 `server.port: 8022` 与 `profiles.active: vllm`；`application-vllm.yaml` 追加 `rag.*`。
3. `VllmClient` 追加 `rerank()` / `tokenize()` / `score()`。
4. 新增 `RagProperties`，启动类 `@EnableConfigurationProperties` 注册它。
5. 新增 `EmbeddingService`（含 `normalize` / `cosine`）。
6. 新增 `VectorStore` + `InMemoryVectorStore`。
7. 新增 `ApiResponse` + `GlobalExceptionHandler` + `AiServiceController`。
8. 网关加 `ai_service` 路由（放在 `/user-serv/**` 之前），重启网关。
9. 前端加 `src/api/aiService.js`。
10. `mvn -pl ai-service -am clean package -DskipTests` → `java -jar ... --spring.profiles.active=vllm`。
11. `curl /api/health`，确认 `embedProbe=OK`、`dimension=1024`。
12. 用 `document-tool` 切 `公司信息介绍.docx` → 调 `/api/knowledge/index` → 调 `/api/knowledge/search` 验证端到端。

验收口径：`/api/embed` 返回 1024 维且批量顺序一致；65 块（递归）/55 块（重叠）全部入库且幂等；「请假天数」类问题能把相关片段排到前面。

---

## 5. 常见错误与排查

| 现象 | 原因 | 处理 |
|---|---|---|
| HTTP 400，提示 `dimensions` 不支持 | bge-m3 非 Matryoshka | 请求体删掉 `dimensions`；`VllmClient` 本就不传 |
| `/api/embed` 502 `vLLM 请求失败` | 8001 未启动 / apiKey 不一致 | `curl /v1/models` 确认；核对 `VLLM_EMBED_BASE_URL` 与 `VLLM_API_KEY` |
| 维度不符异常 | 换了别的嵌入模型 | `expected-dimension` 固定 1024；换模型须同步改 Milvus Collection 维度 |
| 长文本检索效果差 | 8192 token 被静默截断 | 服务层已用 `/tokenize` 预检拒绝；去 `document-tool` 把 `chunkSize` 调小 |
| 相似度普遍偏低/偏高 | 向量未归一化却按点积算 | 开启 `rag.normalize=true`；用 `EmbeddingService.cosine` 而非裸点积 |
| 检索结果顺序错乱 | 8001 返回 `data` 的 `index` 未按输入序 | `VllmClient` 已按 `index` 归位；勿自行改 `Arrays.asList` 顺序 |
| 启动占了 8080 | 未激活 `vllm` profile | 用 `--spring.profiles.active=vllm`，或按 Step 2 把端口写进主配置 |
| 网关 404 | 路由顺序被 `/user-serv/**` 抢先匹配 | `ai_service` 路由必须在 `user_permissions` 之前 |
| 重启后检索不到数据 | `InMemoryVectorStore` 是内存实现 | 正式使用换 `MilvusVectorStore`，接口不变 |
| 检索越权 | 只靠前端传权限字段 | 权限表达式必须服务端依 `X-User-Id` 生成并下推到 `search(filter=...)` |

---

## 6. 引入之后的升级路径（不在本篇实施范围）

按《向量模型接入ai-service应用方案.md》推进：`InMemoryVectorStore` → `MilvusVectorStore`（`archive_chunk_v1` + Alias + `pt_{doc_type}` + `FLOAT_VECTOR(1024)`/COSINE）→ 权限 filter 下推 → RAG 问答与引用溯源 → 内部工具「知识库索引/检索」页。届时**用法与接口不变**，只替换 `VectorStore` 实现并在检索侧增加权限过滤。
