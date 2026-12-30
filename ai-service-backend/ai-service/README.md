# ai-service（AI 智能客服 + RAG 知识管理与向量知识库）

两条业务链路共用同一套向量知识库：

1. **AI 智能客服**（本次所选角色拥有 `ai-chat:view` 权限的账号，如普通用户 / 客服 / 管理员；**人工客服角色 `ROLE_HUMAN_AGENT` 不开放**）：`POST /api/chat/stream`（SSE 流式）或 `POST /api/chat`，用户问题 → 8001 `bge-m3` 向量化 → Milvus 检索（按可访问密级过滤）→ `/v1/rerank` 重排 → 8000 vLLM 对话模型（`qwen3.5-4b`）生成回答，并返回引用的知识片段。前端入口：**客服中心 → AI 智能客服**。
2. **RAG 知识管理**（内部工具，仅 `ROLE_ADMIN` / `ROLE_MANAGER`）：按「知识类型 → 文档 → 切块」组织知识：把文档直接插入或切块后经 8001 的 `bge-m3` 向量化写入向量知识库，**每个切块携带类型、资料等级、备注等业务元信息**，并提供语义检索、重排与元信息查看。
   - **内部工具 → RAG 知识管理**：创建/编辑/删除知识类型；在类型下「添加内容」（上传文件或粘贴文本 × 直接插入或切块入库），查看每篇文档的切块明细，检索测试
   - 内部工具 → 文档提取切块 → 「上传到向量知识库」（同样可选类型与资料等级）

## 启动

```bash
# 1) 先启动 Milvus（首次或机器重启后）
cd ~/milvus && docker compose up -d          # milvus-standalone 19530 / etcd / minio
# 2) 启动 vLLM 模型（本机 macOS）：8001 bge-m3 向量 + 8000 对话模型 qwen3.5-4b
cd vllm && VLLM_SERVICES=embed ./start-mac.sh   # 8001
cd vllm && VLLM_SERVICES=chat  ./start-mac.sh   # 8000（智能客服问答）
# 生产 Linux + GPU 见 vllm/docker-compose.yml
# 3) 再启动 ai-service
java -jar ai-service/target/ai-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=vllm
# 端口 8022；经网关访问 /user-serv/ai-serv/api/**
```

依赖：8000（vLLM 对话模型，AI 智能客服）、8001（bge-m3 向量/重排）、8010（user-permissions，角色核验）、9080（网关）、**19530（Milvus 2.5.x）**、3308（MySQL，AI 客服会话记忆）、6379（Redis，会话缓存）。
权限：`/api/chat/**` 需要网关校验 JWT，并由 `AdminRoleFilter` 按**本次所选角色**（`X-Role-Id`，缺省合并全部角色）实时校验 `ai-chat:view` 权限——人工客服账号（`ROLE_HUMAN_AGENT`，只有「人工客服工作台」权限）调用对话接口返回 `403 当前角色无权使用 AI 智能客服（人工客服账号请前往「人工客服工作台」接待客户）`，权限服务不可用时按 `X-Role-Code` 兜底；所选角色同时决定可检索密级（管理员/经理可到 L1，其余 L4）。其余接口仅 `ROLE_ADMIN` / `ROLE_MANAGER` 可访问。
启动时若连不上 Milvus 会按 `rag.milvus.connect-retries`（默认 10 次 × 2s）重试后明确报错退出；临时需要退回进程内实现可设 `RAG_MILVUS_ENABLED=false`（会重新读取本地 `chunks.json` 快照）。

## 数据模型

- **知识类型** `KnowledgeType`：`id`（`tp-xxxxxxxx`）、`name`（唯一，≤30 字）、`description`（≤200 字）、`builtin`、`createdAt`。首次启动按 `rag.categories` 写入内置类型「军工 / 个人资料 / 公司资料」，之后可自由增删改。
- **文档**（archive）：按 `archiveId = sha256(title|typeId)` 稳定生成，一篇文档下有多条切块；元信息从切块聚合（标题、类型、等级、策略、块数、字符数、时间）。
- **切块** `KnowledgeChunk`：见下表。

**每个切块的元信息**：

| 字段 | 说明 |
|---|---|
| `typeId` / `category` | 所属知识类型 ID 与名称（类型改名会级联刷新 `category`） |
| `level` / `levelLabel` / `资料等级` | 资料密级 `L1~L4`，见下节；创建时设置，缺省 `L4` |
| `remark` / `备注` | 备注，≤500 字 |
| `chunkId` / `archiveId` | `archiveId:index`，入库幂等键与文档 ID |
| `title` / `fileType` | 来源标题、技术文件类型（docx/pdf/md/txt…） |
| `index` / `start` / `end` / `length` | 块序号与原文偏移，支撑引用溯源 |
| `strategy` / `chunkSize` / `chunkOverlap` | `insert_only`（直接插入整块）或 `recursive_symbol` / `overlap_window` 及参数 |
| `model` / `dimension` / `createdAt` | 向量模型（bge-m3）、维度（1024）、入库时间 |

## 资料密级（L1~L4）

| 代码 | 含义 | rank | 可访问说明 |
|---|---|---|---|
| `L1` | 绝密 | 1 | 最高密级；仅 clearance=L1 可见 |
| `L2` | 机密 | 2 | clearance=L1/L2 可见 |
| `L3` | 内部 | 3 | clearance=L1/L2/L3 可见 |
| `L4` | 公开 | 4 | 默认等级；任意 clearance 可见 |

- 创建资料时在 `POST /api/knowledge/index` 传 `level`，**不传默认 `L4`**，非法值返回 400；同一篇文档的所有切块继承该等级。
- 检索时传 `clearance`（可访问密级）：只返回密级不高于它的切块（`clearance=L2` 可检索 L2/L3/L4，不会返回 L1）；不传 `clearance` 表示不过滤。目前为「等级标记 + 检索过滤」，所有可进入内部工具的管理员均可管理全部等级；后续可在网关/问答层按登录用户密级强制注入 `clearance`。

## 接口一览

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/health` | 连通性、1024 维自检、`vectorStore`（`milvus`/`memory`）、`storeSize`、`typeCount`、`chatModel` / `chatProbe`（对话模型探活） |
| GET | `/api/config` | 模型、维度、`vectorStore`、类型列表（含统计）、密级选项 `levels[]`、`defaultLevel`、检索参数（含当前阈值 `scoreThreshold` 与默认值 `defaultScoreThreshold`） |
| GET | `/api/knowledge/types` | 类型列表 + 每类 `docCount` / `chunkCount` + 全局 `typeCount/archiveCount/chunkCount` |
| POST | `/api/knowledge/types` | `{name, description?}` 新建类型（重名 400） |
| PUT | `/api/knowledge/types/{id}` | 改名称 / 描述；改名级联刷新其下切块 `category`，返回 `renamedChunks` |
| DELETE | `/api/knowledge/types/{id}` | 删除类型并级联删除其下全部切块，返回 `removedArchives` / `removedChunks` |
| GET | `/api/knowledge/archives?typeId=` | 某类型下文档列表（聚合块数、字符数、等级、策略、备注、时间） |
| POST | `/api/knowledge/index` | 插入 / 切块入库，见下 |
| GET | `/api/knowledge/list?archiveId=&typeId=&category=` | 已入库切块及完整元信息（含 `content`） |
| POST | `/api/knowledge/search` | `{question, topK?, typeId?, category?, clearance?, rerank?, scoreThreshold?}`，COSINE 候选 + `/v1/rerank` 精排；低于阈值的过滤（`scoreThreshold` 仅本次覆盖，不落盘） |
| GET | `/api/knowledge/retrieval-settings` | 全局检索阈值：`scoreThreshold`、`defaultScoreThreshold`、`min`、`max` |
| PUT | `/api/knowledge/retrieval-settings` | `{scoreThreshold}`（0~1），保存并持久化到 `rag.data-dir/retrieval-settings.json`，检索测试与 AI 客服引用即时生效 |
| DELETE | `/api/knowledge/archive/{archiveId}` | 删除一篇文档的全部切块 |
| POST | `/api/embed` / `/api/rerank` | 向量化 / 重排调试 |
| GET | `/api/chat/info` | 智能客服状态：`model`、`ready`、`availableModels`、`error`、`maxTokens`、`ragTopK`、密级策略、`memory`（会话存储与 Redis 缓存健康状态） |
| POST | `/api/chat` | 非流式问答：返回 `reply` + `references`（引用知识）+ `usage` + `latencyMs` + `conversationId`（本轮问答自动落库） |
| POST | `/api/chat/stream` | 流式问答（SSE）：`status → meta → delta* → done`，异常时 `error`；`meta`/`done` 带 `conversationId`，`done` 带 `conversationTitle` 与 `memoryPersisted` |
| GET | `/api/chat/reference?chunkId=` | 参考知识详情：返回该切块的完整 `content` 与全部元信息（按身份密级校验，越权返回 `403`） |
| GET | `/api/chat/sessions` | 当前用户会话列表（有消息的会话，按最近更新倒序）：`{sessions:[{id,title,messageCount,createdAt,updatedAt}], total}` |
| POST | `/api/chat/sessions` | 新建空会话 `{title?}`，返回 `{id,title,messageCount,createdAt,updatedAt}`（`id` 即 `conversationId`，`cs` + 32 位 hex） |
| GET | `/api/chat/sessions/{conversationId}` | 会话详情：会话元信息 + 最近消息 `messages[]`（含 `references` 元信息，不含引用全文） |
| PUT | `/api/chat/sessions/{conversationId}` | 重命名会话 `{title}`（≤100 字） |
| DELETE | `/api/chat/sessions/{conversationId}` | 删除会话及其消息 |
| DELETE | `/api/chat/sessions/{conversationId}/messages` | 清空会话消息（保留会话与标题） |

### `POST /api/knowledge/index`

```json
{
  "typeId": "tp-xxxxxxxx",
  "title": "公司信息介绍.docx",
  "level": "L2",
  "remark": "2026 版制度，首批入库",
  "fileType": "docx",
  "strategy": "recursive_symbol",
  "chunkSize": 120,
  "chunkOverlap": 20,
  "replace": true,
  "chunks": [{ "index": 0, "start": 0, "end": 88, "length": 88, "text": "..." }]
}
```

- 类型：`typeId` 优先；只传 `category`（类型名称）时按名称匹配，不存在则自动创建（兼容旧版上传页）。
- 直接插入：前端传 1 个切块 + `strategy: "insert_only"`；切块入库：先由 `document-tool` 切片，再把 `chunks` 传进来。
- `replace` 默认 `true`：同一 `archiveId` 重新入库先清旧切块，避免文档变短后残留高位旧块；响应 `replaced` 为清除条数。
- 空文本切块跳过不计入，响应回显 `indexed` / `skipped` / `warnings` / `elapsedMs` / `storeSize` / `level`。

## AI 智能客服（vLLM 对话 + RAG）

### 请求体（`/api/chat` 与 `/api/chat/stream` 通用）

```json
{
  "message": "公司的年假政策是怎样的？",
  "conversationId": "csca644ae2bd3644788b9b198836e4301f",
  "history": [{ "role": "user", "content": "..." }, { "role": "assistant", "content": "..." }],
  "useRag": true,
  "topK": 5,
  "typeId": "tp-xxxxxxxx",
  "category": "公司资料",
  "clearance": "L4",
  "temperature": 0.2,
  "maxTokens": 1024
}
```

- `message`（或 `question`）必填，≤2000 字；`history` 仅接受 `user` / `assistant`，最多携带 `vllm.chat.history-max-messages`（默认 12）条，过长内容截断为 1500 字，且保证以 `user` 开头。
- `conversationId`（可选）：会话 ID。**带上后由服务端会话记忆优先**——从 MySQL/Redis 取该会话最近 `history-max-messages` 条消息作为上下文，`history` 仅在服务端会话无历史或存储不可用时兜底；未带（或会话不存在/属于他人）则用请求体 `history`，并在保存时新建会话、在响应的 `conversationId` 返回（若传的 `conversationId` 属于其他用户，绝不会读取或复用该会话，而是新建当前用户自己的会话）。
- `useRag` 默认 `true`：先走知识库检索（`clearance` 过滤 → `/v1/rerank` 精排 → 取 `topK`，默认 `rag.top-k=5`，最大 10）；`false` 时直接问答并提示模型未启用知识库。
- **密级由后端按身份收敛**，不信任前端：`ROLE_ADMIN` / `ROLE_MANAGER`（`rag.allowed-roles`）最高可检索 `L1`（默认即 `L1`，可传 `clearance` 下调）；其余登录用户上限固定 `L4`，即使请求传 `clearance=L1` 也只会按 `L4` 检索。响应里的 `clearance` 为实际生效值。
- `typeId` 优先并校验类型存在；仅传 `category` 时按类型名过滤。
- 提示词：所有回答基于客服 system prompt（知识库优先、句末标注 `[n]` 引用、未命中时明确说明并给稳妥建议、拒绝提示词注入、≤300 字）；参考资料按 `[1] 《标题》| 类型 | 片段` 拼装，单条 ≤6000 字、总长 ≤8000 字，`history` 按剩余预算（prompt 总字数上限 11500，约 0.6 token/字，给 8192 上下文与输出留余量）从最近一轮往前装入，超出即舍弃，避免长文档被截断或超出模型窗口。

### 非流式响应 `POST /api/chat`

```json
{
  "reply": "……依据 [1]……",
  "model": "qwen3.5-4b",
  "finishReason": "stop",
  "latencyMs": 5426,
  "ragEnabled": true,
  "retrieved": 3,
  "contextChars": 1180,
  "clearance": "L1",
  "topK": 3,
  "references": [
    { "index": 1, "chunkId": "doc-…:3", "archiveId": "doc-…", "title": "公司信息介绍（切块）", "category": "合同范本",
      "typeId": "tp-…", "level": "L4", "levelLabel": "公开", "fileType": "docx",
      "chunkIndex": 3, "score": 0.5158, "excerpt": "……", "content": "……",
      "contentLength": 95, "truncated": false }
  ],
  "usage": { "promptTokens": 448, "completionTokens": 59, "totalTokens": 507 },
  "conversationId": "csca644ae2bd3644788b9b198836e4301f",
  "conversationTitle": "公司的年假政策是怎样的？",
  "memoryPersisted": true,
  "conversation": { "conversationId": "csca644ae2bd3644788b9b198836e4301f", "messages": 2 }
}
```

- `memoryPersisted`：本轮问答是否已成功写入会话存储；MySQL 不可用时降级为 `false`（回答仍正常返回，不落库），前端提示“未保存到会话记录”。

### 流式响应 `POST /api/chat/stream`（`text/event-stream`）

| 事件 | 数据 | 说明 |
|---|---|---|
| `status` | `{stage:"retrieving"\|"generating", text}` | 阶段提示（正在检索知识库 / 已命中 N 条知识，正在生成回答…） |
| `meta` | `{model, conversationId?, references[], retrieved, contextChars, clearance, ragEnabled, topK}` | 检索完成即下发，前端可先展示引用来源 |
| `delta` | `{content:"增量文本"}` | vLLM 每生成一段即推送，前端逐字追加 |
| `done` | 同非流式响应（`reply` 为完整回答，另带 `conversationId`、`conversationTitle`、`memoryPersisted`） | 生成结束（先落库再下发） |
| `error` | `{msg, stage}` | 参数错误 / 检索或模型异常（如对话服务未启动） |

实现要点：`ChatController` 用 `SseEmitter`（240s 超时，配套 `spring.mvc.async.request-timeout=240000`）+ 4 线程池；`VllmClient.streamChat` 用 `java.net.http.HttpClient` 读取 vLLM 的 OpenAI SSE 流（`stream:true`、`include_usage:true`，关闭 Qwen thinking 的 `chat_template_kwargs.enable_thinking=false`），客户端断开时通过回调抛异常中止读取。
异常处理：`AdminRoleFilter` 对 `/api/chat/**` 只要求网关注入的 `X-User-Id`，角色核验失败时按普通用户（`L4`）放行，不阻断对话；知识库/内部工具接口仍严格校验 `ROLE_ADMIN`/`ROLE_MANAGER`。

### 会话记忆与持久化（MySQL + Redis）

多轮记忆由服务端 `ChatMemoryStore` 负责，按会话 `conversationId` 组织，按 `X-User-Id` 归属隔离：

| 存储 | 内容 | 说明 |
|---|---|---|
| MySQL `ai_chat_session` | 会话：`id`（`conversationId`）、`user_id`、`title`、`message_count`、`created_at`、`updated_at` | 首次使用自动 `CREATE TABLE IF NOT EXISTS`；列表只返回有消息的会话，每用户最多 50 条，按最近更新倒序 |
| MySQL `ai_chat_message` | 消息：`id` 自增、`session_id`、`user_id`、`role`、`content`、`error`、`model`、`clearance`、`latency_ms`、`references_json`、`created_at` | 一问一答在**同一事务**写入；`references_json` 只存引用元信息+摘要（剥离全文 `content`，点开时再走 `/api/chat/reference`）；单会话最多保留 200 条（超出裁剪最旧） |
| Redis `zhixiang:chat:history:{conversationId}` | 最近 40 条 `[{role, content}]` JSON | 供拼装模型上下文，TTL 默认 24h；保存一轮后直接回填，读取按 `history-max-messages` 截取最近若干条 |
| Redis `zhixiang:chat:sessions:{userId}` | 会话列表 JSON | TTL 5 分钟；保存 / 重命名 / 删除 / 清空后失效 |

- 会话 ID 由服务端生成：`cs` + 32 位 hex；只有该格式且归属当前用户才视为服务端会话（前端临时 ID `tmp-*` 与旧版本地 ID 不会被后端复用）。
- **降级**：MySQL 不可用（Hikari 连接超时 3s）或报错时熔断 30s，期间读写直接跳过（响应 `memoryPersisted=false`，历史退回请求 `history`），问答不中断；Redis 不可用时熔断 30s、跳过缓存读写，直接走 MySQL。`/api/chat/info` 的 `memory` 字段展示 `dbReady` / `redisReady`。
- 角色查询 `AuthzClient` 带 2s 连接 / 3s 读取超时，失败后 15s 快速失败（`/api/chat/**` 由 `AdminRoleFilter` 按普通用户 L4 放行），避免权限服务或数据库抖动拖慢对话。
- 配置：数据源在 `application.yaml` 的 `spring.datasource`（默认 `jdbc:mysql://127.0.0.1:3308/ai_customer_service`、`root/root`，可用 `CHAT_DB_URL` / `CHAT_DB_USER` / `CHAT_DB_PASSWORD` 覆盖）与 `spring.data.redis`（默认 `127.0.0.1:6379`、密码 `123456`、**database 1**，可用 `CHAT_REDIS_HOST` / `CHAT_REDIS_PORT` / `CHAT_REDIS_PASSWORD` / `CHAT_REDIS_DATABASE` 覆盖）；`chat.memory.*` 在 `application-vllm.yaml`（`CHAT_MEMORY_ENABLED`、`CHAT_MEMORY_REDIS_ENABLED` 可整体关闭）。

### 前端「AI 智能客服」

`ai-service-frontend/src/views/ai-chat/index.vue`：调用 `/api/ai-serv/api/chat/stream`（`fetch` + `ReadableStream` 解析 SSE），逐字渲染回答；引用知识区域默认折叠（点击标题栏展开/收起），展开后点击任意一条引用弹出详情窗，按 `chunkId` 调 `/api/chat/reference` 展示**完整切块内容**与全部元信息（类型、密级、来源文件类型、切片序号、字符区间、切块参数、向量模型、入库时间、备注等），并支持复制全文；输入区可切换「知识库检索」开关。

会话与消息以**服务端为准**：进入页面 `GET /api/chat/sessions` 拉列表并默认打开最近会话、`GET /api/chat/sessions/{id}` 懒加载消息；`localStorage`（`ai-cs-chat-v1:{userId}`，最多 20 个会话 / 每个 80 条消息）仅作首屏缓存与离线兜底，写本地前剥离引用全文。操作均走服务端接口：「新建」`POST /api/chat/sessions`、发问携带 `conversationId`（`done` 回写服务端 ID/标题）、删除 `DELETE /api/chat/sessions/{id}`、清空 `DELETE /api/chat/sessions/{id}/messages`。本地旧版（非 `cs…` 格式）会话仍保留展示，继续提问时自动新建服务端会话；会话服务不可用时降级为本地临时会话，回答下方标注“未保存到会话记录”。

### 转人工意图识别（转接人工客服）

- `service/HumanTransferDetector.isTransferIntent(text)`：纯规则正则识别「转人工 / 找人工 / 人工客服 / 真人 / 不要机器人 / 客服在吗」等转人工意图（文本 >500 字直接判否避免长文误判），不调用大模型。
- 命中时（非流式 `POST /api/chat` 与流式 `POST /api/chat/stream` 均在检索之前短路）：
  - 非流式：正常 `data` 结构（`answer`、`conversationId`、`conversationTitle`、`memoryPersisted` 等）额外带 `transfer=true`、`transferTip`、`model="transfer-router"`、`finishReason="transfer"`；回答固定为「好的，正在为您转接人工客服，请稍候～」。
  - 流式：`status(stage=transfer)` → `meta(model="transfer-router", transfer=true, transferTip)` → `delta` → `done`，同样落库会话记忆（`model=transfer-router`）。
- 前端 `ai-chat` 收到 `transfer=true` 后自动通过 Netty WebSocket（8031）发起转人工并把上一条真实问题带给客服；人工客服服务的分配/排队由 `human-customer-service` 负责，详见该模块 README。
- 未命中（如「什么是人工智能？」）走原有 RAG + 大模型流程，不受影响。

## 向量存储（Milvus）

`VectorStore` 接口的默认实现为 **`MilvusVectorStore`**（SDK `io.milvus:milvus-sdk-java:2.5.8`，Milvus standalone 2.5.14），由 `rag.milvus.enabled` 控制，关闭时退回 `InMemoryVectorStore`。

**集合结构**（默认集合 `ai_knowledge_chunks`，启动时自动创建并 `load`）：

| 列 | 类型 | 说明 |
|---|---|---|
| `chunkId` | VarChar(256) 主键 | `archiveId:index`，upsert 幂等键 |
| `vector` | FloatVector(1024) | `AUTOINDEX` + `COSINE`；检索返回 COSINE 相似度（-1~1，越大越相似） |
| `typeId` / `category` / `level` / `archiveId` | VarChar + `INVERTED` 索引 | 过滤字段 |
| `title` / `remark` / `fileType` / `content` / `strategy` / `model` | VarChar | 元信息；`content` 上限 65535 字节 |
| `idx` / `startPos` / `endPos` / `chunkLength` / `chunkSize` / `chunkOverlap` / `dimension` | Int32 | 块序号、原文偏移、切片参数、维度 |
| `createdAt` | Int64 | 入库时间戳（毫秒） |

- 数值列以 `-1` 作为“未提供”的哨兵，读出时还原为 `null`；`level` 缺省按 `L4`。
- **过滤下推**：`search` 把 `typeId`、`category`、`clearance` 拼成 Milvus scalar filter（`typeId == "..."`、`category == "..."`、`level in ["L2","L3","L4"]`），由 Milvus 服务端先过滤再 ANN 召回；`list` / 删除 / 改名同样走 filter。字符串字面量会转义反斜杠与双引号。
- 写入按每批 200 行 `upsert`；查询/检索统一 `ConsistencyLevel.STRONG`，写入后立即可见；`query` 单次上限 16384 行。
- 类型改名：先按 `typeId` 查出带向量的全部切块，替换 `category` 后批量 `upsert` 回去（向量不变，不重新 embedding）。
- 业务层（Controller / Catalog / 前端）不感知存储实现；切换后端只改 `rag.milvus.enabled`。

**旧数据迁移**：当 Milvus 集合为空（`size()==0`）且本地存在 `rag.data-dir/chunks.json` 时，`LegacySnapshotImporter` 会在启动时把旧快照中的切块（含已算好的 1024 维向量、元信息、密级）原样导入 Milvus；集合已有数据则跳过，不会重复导入。知识类型仍由 `types.json` 维护。

## 持久化

- **切块与向量**：存于 Milvus（容器卷 `~/milvus/volumes`），`ai-service` 重启或换机器只要连同一个 Milvus 即可读到；删除/覆盖/改名都直接作用在集合上。
- **知识类型**：仍由 `rag.data-dir`（默认 `${user.home}/.ai-service/rag`，可用 `RAG_DATA_DIR` 覆盖）下的 `types.json` 维护；`chunks.json` 在 Milvus 模式下仅作为旧数据迁移来源保留，不再写入。
- **AI 客服会话**：存于 MySQL（库 `ai_customer_service`，容器 `AI-Customer-Service-Java`，宿主端口 3308；表 `ai_chat_session` / `ai_chat_message` 启动后首次使用自动建表），Redis（db 1）缓存会话历史与会话列表；问答降级、缓存失效策略见上文「会话记忆与持久化」。
- 回退到内存实现（`RAG_MILVUS_ENABLED=false`）时使用 `chunks.json` 快照。

## 约束与实现说明

- 向量固定 **1024 维 / COSINE**，落库前 L2 归一化；请求 8001 **禁止传 `dimensions`**；`/tokenize` 用 `prompt` 字段做超长预检（>8192 token 拒绝），直接插入整篇超长文档会被拒绝，请改用切块。
- 角色守卫 `security/AdminRoleFilter` 依赖网关注入 `X-User-Id`，再向 8010 实时核验角色：`/api/chat/**` 登录即可用（角色只影响可检索密级上限），其余接口要求 `ROLE_ADMIN`/`ROLE_MANAGER`。
- 菜单与权限：`document-tool/sql/internal-tool-menu.sql`（内部工具分组 4 → RAG知识管理 18 / 按钮 25，仅授权 `ROLE_ADMIN` 与 `ROLE_MANAGER`）。

配置见 `application-vllm.yaml` 的 `vllm.chat.*`（`base-url` 默认 `http://127.0.0.1:8000`、`model` 默认 `qwen3.5-4b`、`temperature`、`max-tokens`、`enable-thinking`、`history-max-messages`）、`vllm.embed.*` 与 `rag.*`（batch-size / top-k / score-threshold / categories / allowed-roles / data-dir / milvus.*）；对应环境变量 `VLLM_CHAT_BASE_URL`、`VLLM_CHAT_MODEL`、`VLLM_API_KEY`、`VLLM_CHAT_ENABLE_THINKING`、`VLLM_CHAT_HISTORY_MAX`。

检索阈值：`rag.score-threshold` 为初始默认值，可在「RAG 知识管理 → 检索阈值」中调整并持久化到 `rag.data-dir/retrieval-settings.json`（`RetrievalSettings`，重启自动恢复）；该阈值对 bge-m3 rerank 得分与未重排的向量相似度统一生效，检索测试与 AI 智能客服引用共用 `RetrievalService`，先按阈值过滤再取 `topK`。
`rag.milvus.*` 环境变量：`MILVUS_URI`（默认 `http://127.0.0.1:19530`）、`MILVUS_COLLECTION`（默认 `ai_knowledge_chunks`）、`MILVUS_DATABASE`、`MILVUS_TOKEN`、`MILVUS_DIMENSION`、`RAG_MILVUS_ENABLED`。
单测 `MilvusVectorStoreTests` 为集成测试：Milvus 可用时用临时集合（dim=4）验证写入/过滤/密级/改名/删除/跨客户端持久化并删除临时集合；不可用时自动跳过。
