# 8001 向量模型（BAAI/bge-m3）接入 ai-service 应用方案

> 方案版本：V1.0（应用方案，实施前评审稿）
> 编制日期：2026-12-28
> 适用范围：`ai-service-backend/ai-service` 模块（端口 8022）
> 依据：《企业档案资料客服系统需求规格说明书-Milvus版》第 5.3 / 6 / 9.2 / 10.3 节、`vllm/docker-compose.yml`、`document-tool/README.md`

---

## 0. 结论摘要

8001 端口已运行一个 **vLLM OpenAI 兼容的 BAAI/bge-m3 向量服务**（1024 维、COSINE、max_model_len 8192），并额外提供 `/v1/rerank`、`/v1/score`、`/tokenize` 能力。`ai-service` 模块中**已有** `VllmProperties` 与 `VllmClient.embed()` 完成了底层 HTTP 接入（含维度校验、禁止传 `dimensions` 的正确处理），但**尚未形成任何业务链路**：无 Controller、无向量存储、无检索、无网关路由、无 RAG 编排、无测试。

因此本期的核心不是"再写一遍 HTTP 客户端"，而是**把已有的 embed 能力包装成服务层，并补齐「切块 → 向量化 → 入库 → 权限过滤检索 → 重排 → 引用溯源 → 问答」的完整链路**，与已有的 `document-tool`（8020 切块服务）、`python-information-deal`（Block IR 提取）、`service-gateway`（9080 鉴权）和 `ai-service-frontend`（`/ai/chat`）对接。

建议分四期推进：**P0 向量化能力服务化（不依赖 Milvus，先可运行可验证）→ P1 接入 Milvus 与权限过滤 → P2 RAG 问答闭环 → P3 前端与运营化**。

---

## 1. 现状盘点与差距分析

### 1.1 8001 服务实测（本次实测结果）

| 项 | 实测值 |
|---|---|
| 进程 | `python3.1` (vLLM-Metal)，`127.0.0.1:8001`，由 `vllm/start-mac.sh` 的 `VLLM_SERVICES=embed` 启动 |
| `/v1/models` | `id=bge-m3`，`root=/Users/Admin/vllm-models/BAAI/bge-m3`，`max_model_len=8192` |
| `POST /v1/embeddings` | 入参 `{"model":"bge-m3","input":[...]}` → `data[i].embedding` 长度 **1024**，`encoding_format=float`，`usage.prompt_tokens` 正常返回 |
| `POST /v1/rerank` | 入参 `{"model":"bge-m3","query":"...","documents":[...]}` → `results[{index, relevance_score}]`，本次「年假5天」0.742 > 「差旅报销标准」0.557，**可直接用作需求 6.3 的重排模型，无需另部署 reranker** |
| `POST /v1/score`、`/tokenize`、`/pooling` | 均可用；`/tokenize` 可用于入库前 token 长度预检 |
| 约束 | **bge-m3 非 Matryoshka 模型，禁止传 `dimensions`**（传了返回 400）；`application-vllm.yaml` 与 `VllmClient` 已正确规避 |

### 1.2 已有资产（可直接复用，不重复建设）

| 资产 | 位置 | 复用方式 |
|---|---|---|
| `VllmProperties` | `config/VllmProperties.java` | `vllm.embed.*`（base-url/model/expected-dimension/超时）与 `vllm.chat.*` 已定义 |
| `VllmClient` | `client/VllmClient.java` | `embed(List<String>) -> List<float[]>` 已实现批量、按 index 归位、1024 维校验；`chat(system,user)` 已实现 |
| `application-vllm.yaml` | `src/main/resources/` | 已定义 8022 端口、8001/8000 地址、bge-m3 1024 维 |
| 文档切块服务 | `document-tool`(8020) | 输出 `chunks[{index,start,end,length,text}]`，两种处理类型与两种切片方式，可导出 JSON |
| Python 提取架构 | `python-information-deal/doc_extractor` | 统一 Block IR + `heading_path` 语义分块，可作离线批量入库来源 |
| 需求规格 Milvus 版 | `project-informations/…Milvus版.docx` | 表 6-1 字段设计、表 6-2 索引设计、表 10-3 对象命名、5.3 权限表达式、9.2 接口 |
| 网关 | `service-gateway`(9080) | JWT 验签 + Redis 白名单会话 + `X-User-Id` 注入 |
| 前端 | `ai-service-frontend` | `src/api/ai.js` 的 `aiApi.chat()` 指向 `/ai/chat`；AI 对话页 `views/ai-chat/index.vue` 已有 |
| 本地依赖缓存 | `~/.m2/repository` | `io.milvus:milvus-sdk-java:2.5.8`、`spring-ai-starter-vector-store-milvus:1.0.3`、MySQL/Redis 驱动均已存在 |

### 1.3 差距清单（本期要解决的问题）

1. `ai-service/pom.xml` 仅 `spring-boot-starter-web`；缺 Milvus SDK、参数校验、Actuator、测试与 JSON 断言依赖。
2. `application.yaml` 未设端口（仅 profile `vllm` 有 8022），默认启动会占 8080。
3. **零 Controller / Service / DTO / 异常处理器 / 配置类**，`AiServiceApplication` 只启了 `VllmProperties`。
4. 无向量库：Milvus 未部署（19530 未监听），Collection、Alias、Partition、索引均未创建。
5. 网关无 `ai-service` 路由；前端 `/ai/chat` 目前无后端承接。
6. 无「切块结果 → 向量化 → 入库」的流水线，也无幂等/增量（sha256）设计。
7. 无权限过滤下推、无重排、无引用溯源、无审计。
8. 无任何单元/集成测试。

---

## 2. 目标与边界

### 2.1 本期目标

- 把 8001 的 `bge-m3` 封装为 `ai-service` 的**向量化基础能力**，对外提供稳定 REST 接口，维度/模型/超时全部可配置且可自检。
- 建立**向量存储抽象**，先跑通最小闭环，再切到 Milvus（对齐需求规格的固定 Schema）。
- 打通 `document-tool` 切块结果 → 向量化入库 → 带权限过滤的语义检索 → 重排 → 引用 → 大模型问答。
- 所有外部接口经网关鉴权；服务端依据 `X-User-Id` 实时取权限，**不信任前端传入的任何权限字段**。

### 2.2 本期不做

- 不重新实现文档解析/切块（复用 `document-tool` 与 `python-information-deal`）。
- 不新建认证体系、不改动 RBAC 五表（仅新增读取角色/密级配置的查询）。
- 不实现完整审批流、转人工、坐席工作台（属需求规格 P1/P3）。
- 不引入 Spring AI 框架（现有 `VllmClient` 已足够，避免自动配置与版本冲突）；Milvus 直接用 `milvus-sdk-java:2.5.8`。

### 2.3 关键约束（必须遵守）

| 约束 | 来源 |
|---|---|
| 向量维度固定 1024，度量 COSINE，Collection 名 `archive_chunk_v1`，Alias `archive_chunk_active` | 需求规格表 6-2 / 10-3 |
| **权限过滤必须下推到 `search(filter=...)`**，禁止先查全库再应用层裁剪 | 需求规格 5.3、表 13 |
| 请求 8001 不得带 `dimensions` | bge-m3 模型限制 |
| 网关身份头成立的前提是下游不可被绕过直连 | 需求规格表 5（安全边界） |
| `max_model_len=8192`，超长切片需先按 token 预检并二次切分 | vLLM 配置 |

---

## 3. 总体架构

```mermaid
flowchart LR
  subgraph Client[前端 ai-service-frontend]
    FE1[AI 对话页 /ai/chat]
    FE2[内部工具·知识库页]
  end
  subgraph GW[service-gateway 9080]
    AUTH[JWT 验签 + Redis 白名单会话 + X-User-Id 注入]
  end
  subgraph AIS[ai-service 8022]
    C[ApiController]
    ES[EmbeddingService]
    IS[KnowledgeIndexService]
    RS[RetrievalService]
    RR[RerankService]
    RG[RagChatService]
    VS[VectorStore 抽象]
    SEC[权限快照 / 过滤器]
  end
  subgraph Ext[外部依赖]
    E8001[vLLM 8001 bge-m3 /v1/embeddings /v1/rerank]
    C8000[vLLM 8000 gemma4:12b /v1/chat/completions]
    MV[Milvus 19530 archive_chunk_v1]
    MY[(MySQL 3308 资料/权限/审计)]
    DT[document-tool 8020 切块结果]
  end
  FE1 --> AUTH --> C
  FE2 --> AUTH --> C
  C --> ES & IS & RS & RG
  ES --> E8001
  IS --> ES
  IS --> DT
  IS --> VS
  RS --> ES
  RS --> SEC --> MY
  RS --> VS --> MV
  RS --> RR --> E8001
  RG --> RS
  RG --> C8000
```

**核心数据流**

1. **入库**：`document-tool` 导出切块 JSON → `KnowledgeIndexService` 映射为 `ArchiveChunk` → `/tokenize` 预检长度 → `EmbeddingService` 批量调用 8001 → `VectorStore.upsert` 写入 Milvus（幂等键 `chunk_id`）。
2. **检索**：问题 → `EmbeddingService.embed(query)` → `SEC` 依据 `X-User-Id` 生成 Milvus `filter` → `VectorStore.search(filter, topK, outputFields)` → `RerankService` 调 `/v1/rerank` 重排 → 返回带引用的候选片段。
3. **问答**：`RagChatService` 用「系统提示 + 检索片段（带来源编号）+ 问题」调用 8000 chat，回答附 `citations[]`；8000 未启动时降级为「仅返回检索片段」并标记 `degraded=true`。

---

## 4. 详细设计

### 4.1 模块分层与类清单

包根：`com.rootbridge.zhixiang.aiservioce`（沿用现有拼写，不改名以免破坏已编译产物）

| 层 | 类 | 职责 |
|---|---|---|
| `config` | `VllmProperties`（已有）、`RagProperties`（新增）、`MilvusProperties`（新增）、`RestClientConfig` | `rag.*`（batch-size、top-k、rerank、timeout）、`milvus.*`（host/port/collection/alias）绑定 |
| `client` | `VllmClient`（已有，扩展 `rerank()`、`tokenize()`）、`MilvusClientFactory` | 8001/8000 的 OpenAI 兼容调用；Milvus v2 SDK 客户端单例 |
| `service` | `EmbeddingService` | 批量向量化：分片、维度校验、token 预检、重试、耗时与失败统计 |
| `service` | `KnowledgeIndexService` | 消费切块结果，映射元数据，幂等 upsert，按 `archive_id` 批量删除，增量（sha256）判定 |
| `service` | `PermissionSnapshotService` | 依 `X-User-Id` 查 MySQL 得 `effective_level / allowed_types / allowed_depts / subject_keys`，生成 filter 表达式 |
| `service` | `RetrievalService` | query 向量化 → 过滤检索 → 组装 `Citation` → 低置信度兜底 |
| `service` | `RerankService` | 调 `/v1/rerank`，按 `relevance_score` 重排取 TopK |
| `service` | `RagChatService` | 组装 prompt、调 8000、附引用、降级与审计 |
| `vector` | `VectorStore`（接口）、`MilvusVectorStore`、`InMemoryVectorStore`（P0/测试用） | 屏蔽存储差异，`upsert/search/deleteByArchiveId/health` |
| `api` | `AiServiceController`、`InternalToolController`、`GlobalExceptionHandler`、`ApiResponse<T>` | REST 入口与统一响应 `{code,data,msg}` |
| `api/dto` | `EmbedRequest/Response`、`IndexRequest/Response`、`SearchRequest/Response`、`ChatRequest/Response`、`Citation`、`ArchiveChunk` | 请求响应模型 |

### 4.2 EmbeddingService（P0 核心）

在 `VllmClient.embed()` 之上增加工程化能力，**不改动已有客户端的维度校验逻辑**：

- `embedBatch(List<String> texts)`：按 `rag.batch-size`（建议 32，vLLM 单次 input 不宜过大）分片调用；每片独立失败隔离，返回 `List<float[]>` 且顺序与输入严格一致。
- 入参净化：空串/纯空白过滤并保留原位置占位；超长文本先调 `/tokenize` 得 `count`，超过 `max_model_len=8192` 时按 8001 的 token 上限二次切分或拒绝并告警（避免 vLLM 静默截断导致语义丢失）。
- 维度双保险：客户端已按 `expected-dimension=1024` 校验；服务层再校验一次并记录 `model/dimension/latency` 到 `/api/health` 与日志。
- 失败策略：连接/读超时按 `vllm.embed.*-timeout`（5s/60s）；最多 2 次重试（仅对 5xx 与连接异常），4xx 直接抛出并带原始响应片段（如误传 `dimensions` 的 400）。
- 幂等：入库侧以 `sha256(archive_id + version + chunk_index + text)` 作增量判定，同一内容重复入库不重复调用 8001。

### 4.3 VectorStore 与两阶段落地

**P0（先可运行、可验证，不依赖 Milvus）**：`InMemoryVectorStore` 用 `ConcurrentHashMap<String, ArchiveChunk>` + 余弦相似度计算，仅用于开发与集成测试；接口与 Milvus 版完全一致。

**P1（正式）**：`MilvusVectorStore` 使用 `io.milvus:milvus-sdk-java:2.5.8`，部署形态按需求规格表 6-2 取 **Milvus Standalone**（本地可先用 `milvusdb/milvus` standalone 或 Milvus Lite 做接口联调）。初始化动作：

1. 创建 Collection `archive_chunk_v1`，Alias `archive_chunk_active`（在线检索只访问别名，为 Schema 升级预留双写切换能力）。
2. 按 `doc_type` 建 Partition `pt_{doc_type}`。
3. `embedding` 字段 `FLOAT_VECTOR(1024)` + `AUTOINDEX/HNSW` + `COSINE`；向量需归一化（bge-m3 输出已接近单位向量，落库前统一 L2 归一化）。
4. 标量字段全部建 `INVERTED` 索引，支撑 5.3 的表达式下推。
5. 一致性级别 `Bounded` 起步；资料下线/提级后同步窗口内以 MySQL 最新权限做二次校验（从严）。

**Collection 字段（严格对齐需求规格表 6-1）**

| 字段 | 类型/索引 | 用途 |
|---|---|---|
| `chunk_id` | VARCHAR，主键（雪花 ID 字符串） | 与 `sys_archive_chunk.id` / `vector_id` 一致，精确删除与引用溯源 |
| `archive_id` | VARCHAR，INVERTED | 按资料批量删除、下线、对账 |
| `doc_type` | VARCHAR，INVERTED / 分区键 | 意图与资料类型过滤、分区裁剪 |
| `security_level` | INT8，INVERTED | L1~L4 密级过滤 |
| `dept_id` / `owner_id` | VARCHAR，INVERTED | 部门与本人范围过滤 |
| `acl_allow_subjects` / `acl_deny_subjects` | ARRAY\<VARCHAR\>，INVERTED | 由 `sys_archive_acl` 同步，`array_contains` 过滤 |
| `status` / `version` / `effective_date` / `expiry_date` | VARCHAR / INT32 / INT64，INVERTED | 只检索已发布且当前有效版本 |
| `title_path` / `page_no` / `content` | VARCHAR / INT32 / VARCHAR | 引用展示与上下文组装 |
| `embedding` | FLOAT_VECTOR(1024)，AUTOINDEX/HNSW，COSINE | 语义检索（**1024 由 8001 实测确认**） |

### 4.4 入库流水线（对接 document-tool）

`document-tool` 的 `/api/extract` 响应字段 → `ArchiveChunk` 映射：

| document-tool 字段 | Milvus / MySQL 落点 |
|---|---|
| `fileName` | `sys_archive.title`、`title_path` 首段 |
| `chunks[i].index` | `chunk_no`；与 `chunk_id` 组成幂等键 |
| `chunks[i].text` | `content`（同时作为 8001 的 embedding 输入） |
| `chunks[i].start / end / length` | `sys_archive_chunk.offset_start/offset_end`，支撑原文回溯 |
| `chunkSize / chunkOverlap / strategy` | 入库审计字段，便于回溯切块策略 |
| `warnings` | 含「需先 OCR」的切片**默认不入库**，进入待处理队列 |

入库流程：登记资料（MySQL `sys_archive`，含 `doc_type`、`security_level`、`dept_id`、`version`、`status`）→ 审批通过触发异步解析 → 调 `document-tool` 取切块或读取其导出 JSON → `PermissionSnapshotService` 补齐 ACL 元数据 → 批量 embed → upsert → 更新 `sys_archive_chunk.vector_id` 与索引状态。**解析/切片/向量化必须异步执行，不阻塞资料登记**（需求规格 10.4）。

### 4.5 检索与权限下推

`PermissionSnapshotService` 依据 `X-User-Id` 实时查 MySQL 得到 `effective_level / allowed_types / allowed_depts / subject_keys`（`U:{userId}`、`R:{roleId}`、`D:{deptId}`），生成 filter（对齐需求规格表 14）：

```text
status == "PUBLISHED" and version == {current_version}
and security_level <= {effective_level}
and doc_type in {allowed_types}
and (dept_id in {allowed_depts} or owner_id == "{userId}")
and array_contains(acl_allow_subjects, "{subject_key}")
and not array_contains(acl_deny_subjects, "{subject_key}")
```

规则：L4 默认附加 `security_level < 4`（走人工审批分支）；`RetrievalService` 在 `search(filter=..., limit=候选数, output_fields=引用字段)` 中一次性下推，**候选数可放大供重排，但绝不在应用层裁剪**；检索结果经 `RerankService`（8001 `/v1/rerank`）按 `relevance_score` 排序取 TopK；低于置信度阈值或零结果时返回统一兜底与审计记录。

### 4.6 RAG 问答

- Prompt 结构：系统提示（限定「只依据给定资料片段回答，区分事实与推断，必须标注来源编号」） + 编号片段（含资料名/密级/版本/页码或章节） + 用户问题。
- 调用 `VllmClient.chat(systemPrompt, userPrompt)` → 8000 `gemma4:12b`；回答附 `citations[]`（`archive_id`、`chunk_id`、`title_path`、`page_no`、`score`），满足需求规格「任一回答可追溯到资料 ID、密级、版本与切片位置」。
- 降级：8000 未启动/超时 → 返回检索片段 + `degraded=true`，不伪造生成内容；8001 不可用 → 检索接口 503（失败关闭，不返回无权限数据）。
- 缓存：检索结果按权限快照维度隔离（Redis），命中缓存仍需复核当前有效权限快照；引用资料在回答期间下线或提级时以检索时刻快照为准且不复用旧缓存。

### 4.7 REST 接口设计

统一响应 `{ code, data, msg }`；路径经网关，前缀 `/user-serv/ai-serv/**`（StripPrefix=2 → `http://localhost:8022/api/**`）。

| 方法 | 路径（服务内） | 说明 | 权限 |
|---|---|---|---|
| GET | `/api/health` | 服务、8001/8000、Milvus 连通性与维度自检 | 经网关鉴权 |
| GET | `/api/config` | 模型、维度、batch、topK、策略等脱敏配置 | 管理员 |
| POST | `/api/embed` | `{texts:[...]}` → `{model,dimension, vectors, elapsedMs}`，纯向量化调试 | 管理员（内部工具） |
| POST | `/api/knowledge/index` | `{archiveId, docType, securityLevel, deptId, version, chunks:[...]}`，幂等入库 | `archive:add` / 管理员 |
| POST | `/api/knowledge/index/from-extract` | 直接接收 `document-tool` 的 extract 响应 JSON 入库 | 管理员 |
| DELETE | `/api/knowledge/archive/{archiveId}` | 按 `archive_id` 批量删除切片并清缓存 | `archive:offline` |
| GET | `/api/knowledge/index-status/{archiveId}` | 解析与向量化进度 | 有权查看该资料 |
| POST | `/api/knowledge/search` | `{question, topK, docType?}` → 带引用与重排分数的片段列表 | 登录用户，服务端强制权限过滤 |
| POST | `/api/chat` | RAG 问答（对齐前端 `aiApi.chat` 的语义） | 登录用户 |
| POST | `/api/rerank` | `{query, documents}` 调试重排 | 管理员 |

> 前端 `ai.js` 现有 `chat()` 指向 `/ai/chat`；实施时改为 `/ai-serv/api/chat`（Vite 代理重写为 `/user-serv/ai-serv/api/chat`），或在网关增加 `/ai/**` 兼容路由，二选一并在 P2 明确。

### 4.8 配置与依赖

`ai-service/pom.xml` 新增（版本均以本地 `~/.m2` 已缓存为准，避免离线编译失败）：

| 依赖 | 版本 | 用途 |
|---|---|---|
| `io.milvus:milvus-sdk-java` | 2.5.8 | Milvus v2 客户端 |
| `org.springframework.boot:spring-boot-starter-validation` | 随父 3.5.16 | DTO 校验 |
| `org.springframework.boot:spring-boot-starter-actuator` | 随父 3.5.16 | 健康检查与指标 |
| `org.springframework.boot:spring-boot-starter-data-redis` | 随父 3.5.16 | 权限隔离缓存 |
| `org.mybatis.spring.boot:mybatis-spring-boot-starter` + `mysql-connector-j` | 3.0.5 / 8.0.33 | 读 `sys_archive*`、`sys_role` 等 |
| `org.projectlombok:lombok` | 1.18.46（父已管理） | 简化 DTO |

`application.yaml`：补 `server.port: 8022`（默认 profile 也固定，避免占 8080）；`application-vllm.yaml` 增加：

```yaml
rag:
  batch-size: 32
  top-k: 5
  candidate-limit: 50
  rerank-enabled: true
  score-threshold: 0.35
  max-input-tokens: 8192
milvus:
  host: ${MILVUS_HOST:127.0.0.1}
  port: ${MILVUS_PORT:19530}
  collection: archive_chunk_v1
  alias: archive_chunk_active
  dimension: 1024
  metric-type: COSINE
```

`service-gateway/application.yaml` 在 `/user-serv/**` 之前新增：

```yaml
- id: ai_service
  uri: http://localhost:8022
  predicates:
    - Path=/user-serv/ai-serv/**
  filters:
    - StripPrefix=2
```

### 4.9 安全设计

1. 所有接口经网关（JWT 验签 + `jwt:session:{jti}` 白名单），`X-User-Id` 只作身份输入。
2. `EmbeddingService` 等内部调试接口加管理员角色守卫（参照 `document-tool` 的 `AdminRoleFilter` 模式，向 `user-permissions` `/system_front/menus` 实时核验 `ROLE_ADMIN`/`ROLE_MANAGER`）。
3. 检索接口的 `filter` **完全由服务端生成**，请求体出现 `securityLevel`/`acl` 等权限字段时直接忽略或拒绝，不参与表达式拼接。
4. 服务仅监听内网/本机，禁止公网直连（需求规格表 5）；生产建议追加网关签名二次校验。
5. 全链路审计：提问、命中资料、拒绝、索引变更写 `sys_audit_log`，含 `trace_id`。

---

## 5. 分阶段实施计划

| 阶段 | 交付物 | 验收口径 |
|---|---|---|
| **P0 向量化能力服务化** | `pom` 依赖、`application.yaml` 端口、`RagProperties`、`EmbeddingService`、`VectorStore` 抽象 + `InMemoryVectorStore`、`AiServiceController` 的 `/api/embed`、`/api/config`、`/api/health`、`GlobalExceptionHandler`、`ApiResponse`、单元测试、网关 `ai_service` 路由 | 经网关 `POST /api/embed` 用真实 8001 返回 1024 维；批量顺序一致；空串/超长/4xx 有明确响应；`npm`/Maven 全绿 |
| **P1 向量库与权限过滤** | 部署 Milvus Standalone、初始化 `archive_chunk_v1` + Alias + Partition + 索引、`MilvusVectorStore`、`KnowledgeIndexService`（含 `/from-extract` 对接 document-tool）、`PermissionSnapshotService`、`RetrievalService`、`RerankService`、MySQL 资料/ACL 读取与 `sys_archive_chunk` 写入 | 用 `公司信息介绍.docx` 的切块结果入库成功；检索 `filter` 可在 Milvus 查询日志中确认已下推；不同角色用户结果严格受 `effective_level` 限制；重排分数单调；下线按 `archive_id` 立即移除 |
| **P2 RAG 问答闭环** | `RagChatService`、`/api/chat`、引用 `citations[]`、Redis 权限隔离缓存、降级策略、审计写入、前端 `ai.js` 路径改造 | 8000 启动时回答附可追溯引用；8000 未启动降级返回片段且 `degraded=true`；权限变更后缓存不越权；任一回答可查审计 |
| **P3 运营与优化** | 内部工具「知识库索引/检索」页、索引状态与对账、Actuator 指标（检索 P95、过滤选择率、8001 耗时）、压测与索引参数调优 | Dashboard 可见关键指标；按需求规格 11 章验收项完成压测与调优记录 |

**前置依赖**：P1 需先确认 Milvus 部署形态（需求规格 Q11）；P2 需 8000 chat 服务启动（当前未运行）；P1/P2 均需资料密级与资料类型清单（Q2/Q3）。若 Milvus 暂不部署，P0 可独立完成并通过 `InMemoryVectorStore` 验证全部服务层逻辑。

---

## 6. 验证方案（可直接执行）

### 6.1 基础连通性

```bash
# 8001 模型与维度
curl -s http://localhost:8001/v1/models | python3 -c "import sys,json; d=json.load(sys.stdin)['data'][0]; print(d['id'], d['max_model_len'])"
curl -s -X POST http://localhost:8001/v1/embeddings -H 'Content-Type: application/json' \
  -d '{"model":"bge-m3","input":["年假有几天","差旅住宿费标准"]}' \
  | python3 -c "import sys,json; d=json.load(sys.stdin); print(len(d['data'][0]['embedding']), d['usage'])"
# ai-service 自检
curl -s -H "Authorization: Bearer $TOKEN" http://localhost:9080/user-serv/ai-serv/api/health
```

### 6.2 功能验证清单

| 编号 | 用例 | 期望 |
|---|---|---|
| V1 | `/api/embed` 单条与 32 条批量 | 返回向量维度恒为 1024，顺序与输入一致 |
| V2 | 空串、纯空白、含 emoji 文本 | 不抛异常；占位/告警明确；不截断代理对 |
| V3 | 超 8192 token 文本 | `/tokenize` 预检命中，二次切分或明确告警，不静默截断 |
| V4 | 误传 `dimensions` | 由服务端拦截并给出可读错误（不把 400 原样透传） |
| V5 | 用 document-tool 导出 JSON 调 `/from-extract` | 65 块（递归）或 55 块（重叠）全部入库，`chunk_id` 幂等，重复调用不重复写 |
| V6 | 同一问题不同角色检索 | `filter` 含各自 `security_level`/`doc_type`；无权片段不进入上下文 |
| V7 | `/api/rerank` | 相关度高的片段排在前面，与 8001 实测分数一致 |
| V8 | 8000 未启动 | `/api/chat` 返回检索片段 + `degraded=true`，不伪造答案 |
| V9 | 资料下线 | `deleteByArchiveId` 后检索不再命中，缓存同步清理 |
| V10 | 单元测试 | `EmbeddingService` 分片/顺序/重试、`PermissionSnapshotService` 表达式生成、VectorStore 余弦检索，均可用 Mock 无需真实 8001/Milvus |

### 6.3 回归

- Maven：`~/.m2/wrapper/dists/apache-maven-3.10.2/56124771/bin/mvn -pl ai-service -am test`
- 前端：`cd ai-service-frontend && npm run build`
- 端到端：经 `9080` 网关用管理员 JWT + Redis 会话验证 `/api/embed`、`/api/knowledge/search`、`/api/chat`；普通用户验证无越权数据。

---

## 7. 风险与缓解

| 风险 | 影响 | 缓解 |
|---|---|---|
| 8001 单机、无鉴权、mac 本地 Metal 后端 | 生产不可用、并发受限 | 生产切 `vllm/docker-compose.yml` 的 GPU 部署；内网隔离 + `VLLM_API_KEY`；`rag.batch-size` 与并发上限保护 |
| 维度/度量不一致（1024 / COSINE 写死在各处） | 入库或检索报错、相似度失真 | 单一配置源 `milvus.dimension` 与 `vllm.embed.expected-dimension` 启动时一致性校验，不一致直接启动失败 |
| bge-m3 不支持 `dimensions` | 400 | `VllmClient` 已规避，服务层 DTO 不暴露该字段 |
| 8192 token 截断 | 长切片语义丢失 | `/tokenize` 预检 + 二次切分；入库前记录 token 数 |
| Milvus 未部署 | P1 阻塞 | P0 用 `InMemoryVectorStore` 独立完成；P1 前明确部署形态（Q11） |
| 权限先查后裁 | 越权泄露 | 强制 `search(filter=...)`，代码评审与 Milvus 查询日志双重核验（需求规格 11 章） |
| 权限变更后缓存复用 | 越权命中 | 缓存按权限快照隔离，命中后复核 MySQL 最新权限 |
| 8000 chat 未启动 | 问答不可用 | 降级为检索片段 + `degraded=true`；L4 默认走人工审批分支 |
| 网关身份头被伪造 | 越权 | 内网隔离/网关签名二次校验；内部调试接口再加角色守卫 |

---

## 8. 待确认清单（对齐需求规格 Q 系列）

| 编号 | 事项 | 影响 | 建议默认值（可先按此实施） |
|---|---|---|---|
| Q6 | Embedding/生成模型选型 | 3.3 / 6.2 | **已由本次确认：bge-m3（8001）、gemma4:12b（8000）** |
| Q7 | 切片长度、TopK、重排策略、置信度阈值 | 5.4 / 6.2 / 6.3 | chunkSize 500 / overlap 50（或重叠窗口）、TopK 5、候选 50、重排用 8001 `/v1/rerank`、阈值 0.35 |
| Q11 | Milvus 部署形态、分区键、索引参数、一致性级别 | 3.3 / 6.5 / 10.3 | Standalone 起步、`pt_{doc_type}`、AUTOINDEX + INVERTED、Bounded |
| Q2/Q3/Q4 | 密级命名、资料类型清单、角色默认 max_archive_level | 4.x / 5.3 | 需业务确认后填 `PermissionSnapshotService` 的映射表 |
| Q5 | L4 是否允许 AI 自动回答 | 4.1 / 6.3 | 默认不允许，附加 `security_level < 4` |
| Q9 | 资料总量、并发量、性能指标 | 11.2 / 11.3 | 压测阶段确认；P0 不设硬指标 |
| 新增 | ai-service 端口与网关前缀 | 部署 | 8022、`/user-serv/ai-serv/**`（StripPrefix=2） |

---

## 9. 附录：关键命令与字段映射

**启动顺序**：MySQL(3308) → Redis(6379) → `user-permissions`(8010) → `service-gateway`(9080) → vLLM 8001（已运行）/8000 → Milvus(19530，P1) → `ai-service`(8022) → 前端(5173)。

```bash
# ai-service 启动（profile vllm 已含 8001/8000 配置）
java -jar ai-service/target/ai-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=vllm

# vLLM 服务（mac 本地，8001 当前已运行）
VLLM_SERVICES=embed ./vllm/start-mac.sh

# 从 document-tool 导出切块 JSON（P1 入库数据源）
python3 -m doc_extractor.cli extract ../company-information/公司信息介绍.docx -o ./out --format json
# 或经网关调用 /api/extract 后用前端「导出 JSON」
```

**`/api/embed` 响应示例**

```json
{
  "code": 200,
  "data": {
    "model": "bge-m3",
    "dimension": 1024,
    "count": 2,
    "elapsedMs": 86,
    "vectors": [[-0.0413, 0.0036, "..."], ["..."]]
  },
  "msg": "ok"
}
```

**`/api/knowledge/search` 响应示例**

```json
{
  "code": 200,
  "data": {
    "question": "年假有几天",
    "topK": 5,
    "degraded": false,
    "results": [{
      "chunkId": "1987654321000000001",
      "archiveId": "1987654321000000000",
      "title": "公司规章制度",
      "titlePath": "第六章 休假管理",
      "pageNo": null,
      "content": "带薪年休假 5—15天：满1年不满10年5天……",
      "vectorScore": 0.83,
      "rerankScore": 0.74,
      "securityLevel": 1,
      "version": 1
    }]
  },
  "msg": "ok"
}
```

**与既有文档/服务的对齐关系**

| 已有产物 | 在本方案中的角色 |
|---|---|
| `document-tool`(8020) | 切块数据源（两种处理类型 × 两种切片方式） |
| `python-information-deal` | 离线批量提取与 Block IR，可作 `/from-extract` 之外的第二入库通道 |
| `company-information/*.docx` | 首批入库验证样本（14 份，含制度、介绍、方案、10 份简历） |
| 需求规格 Milvus 版 | Collection Schema、权限表达式、接口与运维设计的唯一规范来源 |
| `service-gateway` | 统一鉴权与路由，新增 `ai_service` 路由 |
| `ai-service-frontend` | AI 对话页接 `/api/chat`，内部工具页接 `/api/embed`、`/api/knowledge/*` |
