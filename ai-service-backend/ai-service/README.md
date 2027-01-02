# ai-service（AI 智能客服 + RAG 知识管理与向量知识库）

两条业务链路共用同一套向量知识库：

1. **AI 智能客服**（本次所选角色拥有 `ai-chat:view` 权限的账号，如普通用户 / 客服 / 管理员；**人工客服角色 `ROLE_HUMAN_AGENT` 不开放**）：`POST /api/chat/stream`（SSE 流式）或 `POST /api/chat`，用户问题 → 向量化（默认硅基流动 `BAAI/bge-m3`）→ Milvus 检索（按可访问密级过滤）→ 重排（默认硅基流动 `BAAI/bge-reranker-v2-m3`）→ 8000 vLLM 对话模型（`qwen3.5-4b`）生成回答，并返回引用的知识片段。前端入口：**客服中心 → AI 智能客服**。
2. **RAG 知识管理**（内部工具，仅 `ROLE_ADMIN` / `ROLE_MANAGER`）：按「知识类型 → 文档 → 切块」组织知识：把文档直接插入或切块后经 `BAAI/bge-m3` 向量化写入向量知识库，**每个切块携带类型、资料等级、备注等业务元信息**，并提供语义检索、重排与元信息查看。
   - **内部工具 → RAG 知识管理**：创建/编辑/删除知识类型；在类型下「添加内容」（上传文件或粘贴文本 × 直接插入或切块入库），查看每篇文档的切块明细，检索测试
   - 内部工具 → 文档提取切块 → 「上传到向量知识库」（同样可选类型与资料等级）

## 启动

```bash
# 1) 先启动 Milvus（首次或机器重启后）
cd ~/milvus && docker compose up -d          # milvus-standalone 19530 / etcd / minio
# 2) 启动 vLLM 对话模型（本机 macOS，8000）；向量/重排默认走硅基流动远程接口，不再启动本地 8001
cd vllm && VLLM_SERVICES=chat  ./start-mac.sh   # 8000（智能客服问答）
# 3) 再启动 ai-service（在项目根目录执行；SILICONFLOW_API_KEY 取自根目录 .env 的 apikey，不写死在仓库配置里）
export SILICONFLOW_API_KEY="$(sed -n 's/^apikey=//p' .env | tr -d '\r\n')"
java -jar ai-service-backend/ai-service/target/ai-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=vllm
# 端口 8022；经网关访问 /user-serv/ai-serv/api/**
# 回退本地 8001 向量服务（可选）：vllm: VLLM_SERVICES=embed ./start-mac.sh，ai-service 追加环境变量
#   VLLM_EMBED_BASE_URL=http://127.0.0.1:8001 VLLM_EMBED_MODEL=bge-m3 VLLM_RERANK_MODEL=bge-m3 VLLM_EMBED_TOKENIZE_SUPPORTED=true
```

依赖：8000（vLLM 对话模型，AI 智能客服）、**硅基流动 API（`https://api.siliconflow.cn`，向量 `BAAI/bge-m3` + 重排 `BAAI/bge-reranker-v2-m3`，需 `SILICONFLOW_API_KEY`）**、8010（user-permissions，角色核验）、9080（网关）、**19530（Milvus 2.5.x）**、3308（MySQL，AI 客服会话记忆）、6379（Redis，会话缓存）。
权限：`/api/chat/**` 需要网关校验 JWT。`AdminRoleFilter` 是策略链调度器，按路径选择 `RequestGuard` 守卫：`ChatAccessGuard`（按本次所选角色 `X-Role-Id`，缺省合并全部角色，校验 `ai-chat:view` 并解析角色可访问等级集合写入 `X-Doc-Levels`/`X-Doc-Clearance`，人工客服账号 `ROLE_HUMAN_AGENT` 返回 403，权限服务不可用时按 `X-Role-Code` 兜底、等级按 `L4` 保守兜底）；`SessionViewGuard`（`/api/session-records/**` 与 `/api/dashboard/**` 校验 `sessions:view`）；`AdminToolGuard`（兜底，知识库管理等其余接口要求 `ROLE_ADMIN` / `ROLE_MANAGER`，即 `rag.allowed-roles`）。对话链路统一用 `DocAccessScope` 值对象表达访问范围：`ChatAccessContextResolver` 解析角色等级集合 ∩ 请求体 `clearance` 上限（只能收窄），检索、参考详情与状态展示都以该对象为准。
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

## 资料等级与角色访问控制（L1~L4）

| 代码 | 含义 | rank | 说明 |
|---|---|---|---|
| `L1` | 绝密 | 1 | 最高密级 |
| `L2` | 机密 | 2 | 次于绝密 |
| `L3` | 内部 | 3 | 内部资料 |
| `L4` | 公开 | 4 | 默认等级 |

- **资料等级设置在知识类型上**：每个知识类型有一个资料等级（`L1` 绝密 ~ `L4` 公开，默认 `L4`），在 RAG 知识管理「编辑类型 → 资料等级」（`POST /api/knowledge/types` / `PUT /api/knowledge/types/{id}` 的 `level` 字段）中设置。该类型下的全部文档（`POST /api/knowledge/index`）自动继承所属类型的等级，不在文档级单独设置；修改类型等级时同步重写该类型下全部切块的 `level` 元数据（不重新向量化，即时生效，返回 `levelChanged` / `updatedChunks`）。
- **角色按等级访问**：角色管理（`/system_front/roles`）的 `docLevels` 为该角色可访问的等级集合，可任意勾选 1~4 个等级（如仅 `["L4"]`、`["L3","L4"]`，甚至 `["L1","L4"]`）；旧字段 `docLevel` 兼容保留为集合中的最高等级。`ROLE_ADMIN` 固定为 `L1,L2,L3,L4` 全部等级。`/system_front/menus` 返回当前所选角色的 `docLevels`（旧 token 未带角色时取全部正常角色的并集）。
- **检索过滤**：AI 智能客服按 `X-Doc-Levels`（`ChatAccessGuard` 依据角色 `docLevels` 写入）生成 `DocAccessScope`，只命中 `level` 属于该集合的切块（Milvus 下推 `level in [...]`）；请求体可选的 `clearance` 仅作为本次检索上限再收窄（结果 = 角色集合 ∩ clearance 层级范围，如角色可访问 L3/L4，本次传 `L4` 则只看公开资料），即使传 `L1` 也不会超出角色可访问集合；权限服务不可用时按 `L4` 保守兜底。`/api/chat/reference` 同样按集合精确校验（非连续集合如 `[L1,L4]` 不会被「最高等级 L1」放大而读到 L2/L3）。知识库管理页「检索测试」由页面传 `clearance`，不按角色等级集合限制（不传 clearance 即不限等级）。
- 旧数据迁移：user-permissions 启动时把 `sys_role_doc_level` 旧单值语义展开写入 `doc_levels`（L1→L1~L4、L2→L2~L4、L3→L3~L4、L4→L4），仅填充为空的行；`ai-service` 在缺少 `X-Doc-Levels` 时也按旧 `X-Doc-Clearance` 层级展开兜底；旧知识类型快照缺少 `level` 字段时按默认 `L4` 处理（旧 `allowedRoles` 字段已废弃并忽略）。

## 接口一览

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/health` | 连通性、1024 维自检、`vectorStore`（`milvus`/`memory`）、`storeSize`、`typeCount`、`chatModel` / `chatProbe`（对话模型探活） |
| GET | `/api/config` | 模型、维度、`vectorStore`、类型列表（含统计）、密级选项 `levels[]`、`defaultLevel`、检索参数（含当前阈值 `scoreThreshold` 与默认值 `defaultScoreThreshold`） |
| GET | `/api/knowledge/types` | 类型列表（含 `level` / `levelLabel`）+ 每类 `docCount` / `chunkCount` + 全局 `typeCount/archiveCount/chunkCount` |
| POST | `/api/knowledge/types` | `{name, description?, level?}` 新建类型（重名 400；`level` 默认 `L4`，非法值 400） |
| PUT | `/api/knowledge/types/{id}` | 改名称 / 描述 / `level`；改名级联刷新其下切块 `category`（`renamedChunks`），改等级同步刷新其下全部切块 `level`（`levelChanged` / `updatedChunks`） |
| DELETE | `/api/knowledge/types/{id}` | 删除类型并级联删除其下全部切块，返回 `removedArchives` / `removedChunks` |
| GET | `/api/knowledge/archives?typeId=` | 某类型下文档列表（聚合块数、字符数、等级、策略、备注、时间） |
| POST | `/api/knowledge/index` | 插入 / 切块入库，见下（资料等级继承所属类型，无需传 `level`） |
| GET | `/api/knowledge/list?archiveId=&typeId=&category=` | 已入库切块及完整元信息（含 `content`） |
| POST | `/api/knowledge/search` | `{question, topK?, typeId?, category?, clearance?, rerank?, scoreThreshold?}`，COSINE 候选 + `/v1/rerank` 精排；低于阈值的过滤（`scoreThreshold` 仅本次覆盖，不落盘） |
| GET | `/api/knowledge/retrieval-settings` | 全局检索阈值：`scoreThreshold`、`defaultScoreThreshold`、`min`、`max` |
| PUT | `/api/knowledge/retrieval-settings` | `{scoreThreshold}`（0~1），保存并持久化到 `rag.data-dir/retrieval-settings.json`，检索测试与 AI 客服引用即时生效 |
| DELETE | `/api/knowledge/archive/{archiveId}` | 删除一篇文档的全部切块 |
| POST | `/api/embed` / `/api/rerank` | 向量化 / 重排调试 |
| GET | `/api/chat/info` | 智能客服状态：`model`、`ready`、`availableModels`、`error`、`maxTokens`、`ragTopK`、`docClearance`（当前所选角色的文档访问密级）、`memory`（会话存储与 Redis 缓存健康状态） |
| POST | `/api/chat` | 非流式问答：返回 `reply` + `references`（引用知识）+ `usage` + `latencyMs` + `conversationId`（本轮问答自动落库） |
| POST | `/api/chat/stream` | 流式问答（SSE）：`status → meta → delta* → done`，异常时 `error`；`meta`/`done` 带 `conversationId`，`done` 带 `conversationTitle` 与 `memoryPersisted` |
| GET | `/api/chat/reference?chunkId=` | 参考知识详情：返回该切块的完整 `content` 与全部元信息（按身份密级校验，越权返回 `403`） |
| GET | `/api/chat/sessions` | 当前用户会话列表（有消息的会话，按最近更新倒序）：`{sessions:[{id,title,messageCount,createdAt,updatedAt}], total}` |
| POST | `/api/chat/sessions` | 新建空会话 `{title?}`，返回 `{id,title,messageCount,createdAt,updatedAt}`（`id` 即 `conversationId`，`cs` + 32 位 hex） |
| GET | `/api/chat/sessions/{conversationId}` | 会话详情：会话元信息 + 最近消息 `messages[]`（含 `references` 元信息，不含引用全文） |
| PUT | `/api/chat/sessions/{conversationId}` | 重命名会话 `{title}`（≤100 字） |
| DELETE | `/api/chat/sessions/{conversationId}` | 删除会话及其消息 |
| DELETE | `/api/chat/sessions/{conversationId}/messages` | 清空会话消息（保留会话与标题） |
| GET | `/api/session-records` | **会话记录**（跨 AI 与人工客服只读视图，需 `sessions:view` 权限）：`keyword` / `type(AI\|HUMAN)` / `status(OPEN 进行中含排队 \| ENDED 已结束 \| WAITING\|ACTIVE\|DONE\|CLOSED\|EMPTY)` / `startDate` / `endDate`（`yyyy-MM-dd`，按 Asia/Shanghai 自然日，左闭右开）/ `page` / `size`（默认 10，最大 100），按最近更新时间倒序；返回 `{records[], total, page, size, pages}` |
| GET | `/api/session-records/{type}/{sessionId}` | **会话详情**：统一元信息 + `messages[]`（`senderRole`：AI 为 `user`/`ai`，人工为 `user`/`agent`/`system`，含 `senderName`、`content`、`createdAt`）；不存在返回 `code=404`，非法类型 `code=400`；人工会话额外返回 `acceptedAt` / `closedAt` / `endedBy` / `aiConversationId` |
| GET | `/api/dashboard/overview` | **工作台运营统计**（真实会话数据，需 `sessions:view` 权限）：返回 `today`（今日 AI / 人工 / 总会话数）、`stats`（今日会话 / 今日活跃用户 / AI 解决率 / 平均响应 四张卡片，含 `value`、`hint`、`tip`、`trendText`、`tone(good\|bad\|flat)`）、`trend`（最近 7 天 `days` / `weekdays` / `aiSessions` / `humanSessions` / 合计与 `rangeLabel`） |

### 会话记录（`/api/session-records`）

- **数据来源**：同一 MySQL 库的 `ai_chat_session` / `ai_chat_message`（AI 智能客服）与 `human_chat_session` / `human_chat_message`（人工客服），客户展示名关联 `sys_user`（`nickname` → `username`）；实现见 `repository/SessionRecordRepository`（服务层 `service/SessionRecordService`）（`UNION ALL` 统一成 `type / sessionId / userId / userName / agentName / question / lastMessage / status / statusLabel / messageCount / createdAt / updatedAt`）。只读，不修改任何会话。
  - 状态取值：人工 `WAITING` 排队中 / `ACTIVE` 进行中 / `CLOSED` 已结束；AI `message_count>0` 为 `DONE` 已完成、否则 `EMPTY` 未开始。`status=OPEN` 等价 `IN ('WAITING','ACTIVE')`，`status=ENDED` 等价 `IN ('DONE','EMPTY','CLOSED')`。
  - 排序规则：`updated_at DESC`（人工取 `closed_at`，未结束取 `updated_at`）。
  - 排序规则冲突：`ai_chat_*` 字符列为 `utf8mb4_general_ci`，`human_chat_*` 与 `sys_user` 为 `utf8mb4_0900_ai_ci`，`UNION` 中 AI 侧显式 `COLLATE utf8mb4_0900_ai_ci`；关联客户用 `u.id = CAST(s.user_id AS UNSIGNED)`，避免 Illegal mix of collations。
  - `keyword` 对客户名 / 咨询内容 / 最近消息 / 客服名 / 会话编号做 `LIKE` 模糊匹配（`%`、`_` 已转义为字面量）；详情消息最多返回 1000 条。
- **访问控制**：`AdminRoleFilter` 对 `/api/session-records/**` 按当前所选角色（`X-Role-Id`，缺省合并全部角色）实时校验 `sessions:view` 权限，无权限返回 HTTP 403 `无访问权限：当前角色无权查看会话记录`；权限服务不可用返回 503。默认授权：`ROLE_ADMIN`、`ROLE_MANAGER`、`ROLE_CUSTOMER_SERVICE`；`ROLE_USER` 与 `ROLE_HUMAN_AGENT` 无权限（侧边栏也不显示「会话记录」，工作台不展示「查看会话记录」入口与「最近会话」卡片）。
- **前端**：`ai-service-frontend` 的「客服中心 → 会话记录」（`/sessions`，`views/sessions/index.vue`）调用上述接口；工作台「最近会话」取 `GET /api/session-records?page=1&size=5`。

### 工作台运营统计（`/api/dashboard/overview`）

- **实现**：`repository/DashboardRepository`（只读 `JdbcTemplate` 聚合）+ `service/DashboardService` + `controller/DashboardController`；所有时间口径为 Asia/Shanghai 自然日（`[当日 00:00:00, 次日 00:00:00)` 毫秒区间）。
- **指标口径**：
  - 今日会话 = 当日新建的 `ai_chat_session` 数 + `human_chat_session` 数；卡片提示给出 AI / 人工拆分；环比对比昨日总数。
  - 今日活跃用户 = 当日在两类会话中出现过的去重客户数（`user_id` 字符串去重，同一客户跨 AI / 人工只计一次）；提示给出 AI / 人工各自去重人数。
  - AI 解决率 = 当日已产生消息（`message_count > 0`）的 AI 会话中，未被 `human_chat_session.ai_conversation_id` 关联转人工的比例；无有效 AI 会话显示 `—`；环比单位为「个百分点」。
  - 平均响应 = 当日 `ai_chat_message` 中 `role='assistant' AND error=0 AND latency_ms IS NOT NULL` 的平均耗时（毫秒转秒，保留两位小数）；无数据显示 `—`；越低越好（下降为绿色 good）。
  - 最近 7 天趋势 = 含今天在内的 7 个自然日，逐日统计 AI / 人工新建会话数（`days` 为 `MM-dd`，最后一天为今天；`weekdays` 为中文星期；`rangeLabel` 形如 `12-24 ~ 12-30`）。
- **趋势文案**：`trendText` 由后端生成（如 `较昨日 +12.5%`、`较昨日 -14.1 个百分点`、`较昨日 -0.08 s`、`与昨日持平`、`昨日无数据`、`今日暂无 AI 会话`），`tone` 为 `good / bad / flat`，前端只负责着色与箭头。
- **访问控制**：与 `/api/session-records/**` 相同，`AdminRoleFilter` 校验当前所选角色的 `sessions:view` 权限，无权限返回 HTTP 403 `无访问权限：当前角色无权查看工作台统计`，权限服务不可用返回 503；默认授权 `ROLE_ADMIN`、`ROLE_MANAGER`、`ROLE_CUSTOMER_SERVICE`，`ROLE_USER` 与 `ROLE_HUMAN_AGENT` 无权限。
- **前端**：`views/dashboard/index.vue` 调用 `GET /ai-serv/api/dashboard/overview`（`api/dashboard.js#getOverview`），展示欢迎横幅（按小时问候 + 今日会话摘要）、四张指标卡（含口径说明 tooltip 与环比）、最近 7 天趋势柱状图（全部 / AI / 人工切换、纵轴自适应、悬停明细、数值标签、今天高亮）与最近会话；无 `sessions:view` 权限的普通用户不请求统计与最近会话接口，只展示欢迎横幅、快捷入口（AI 对话 / 个人中心）与引导卡片。`utils/mock.js` 中演示用 `dashboardStats` / `weeklyTrend` 已删除。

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
- `useRag` 默认 `true`：先走知识库检索（`clearance` 过滤 → `/v1/rerank` 精排 → 取 `topK`，默认 `rag.top-k=5`，最大 10）；`false` 时直接问答并提示模型未启用知识库。向量服务不可用（硅基流动超时/密钥失效或回退模式下本地 8001 未启动）时本轮**降级为无知识库回答**（`meta` / `done` 带 `ragDegraded=true`、`retrieved=0`，不再直接报「回答失败」），模型会提示知识库暂不可用并建议稍后重试；`/v1/embeddings`、`/v1/rerank` 等网络异常统一转为 `VllmException`（`向量服务连接失败（当前 base-url）：原因`）。
- **等级由角色配置决定，不信任前端**：当前所选角色的可访问等级集合取「角色管理 → 可访问文档等级」勾选的 `docLevels`（超级管理员固定 L1~L4 全部；未配置按 `["L4"]`；旧 token 未带所选角色时取全部正常角色并集），请求可传 `clearance` 进一步下调（结果 = 角色集合 ∩ clearance 可访问范围），但不能超出角色集合。权限服务不可用时按 `L4` 保守兜底。响应里的 `clearance` 为实际生效值。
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

实现要点：`controller/ChatStreamEmitter` 作为 SSE web 适配器用 `SseEmitter`（240s 超时，配套 `spring.mvc.async.request-timeout=240000`）+ 4 线程池，业务编排在 `service/ChatConversationService`；`VllmClient.streamChat` 用 `java.net.http.HttpClient` 读取 vLLM 的 OpenAI SSE 流（`stream:true`、`include_usage:true`，关闭 Qwen thinking 的 `chat_template_kwargs.enable_thinking=false`），客户端断开时通过回调抛异常中止读取。
异常处理：`AdminRoleFilter` 对 `/api/chat/**` 只要求网关注入的 `X-User-Id`，角色核验失败时按普通用户（`L4`）放行，不阻断对话；知识库/内部工具接口仍严格校验 `ROLE_ADMIN`/`ROLE_MANAGER`。

### 会话记忆与持久化（MySQL + Redis）

多轮记忆由服务端 `repository/ChatMemoryRepository` 负责（经 `service/ChatSessionService` 调用），按会话 `conversationId` 组织，按 `X-User-Id` 归属隔离：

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
- **过滤下推**：`search` 把 `typeId`、`category`、可访问等级集合、`allowedTypeIds` 拼成 Milvus scalar filter（`typeId == "..."`、`category == "..."`、`level in ["L3","L4"]`、`typeId in [...]`），由 Milvus 服务端先过滤再 ANN 召回；`list` / 删除 / 改名同样走 filter。字符串字面量会转义反斜杠与双引号。
- 写入按每批 200 行 `upsert`；`query` 单次上限 16384 行。一致性级别：常规读取用 `SESSION`（实测 10~30ms）；`STRONG` 在 standalone 上每次查询都要等待全局时间戳同步，固定多耗 300~450ms，曾导致知识类型 / 文档列表 / 检索接口响应 350ms+。但 `SESSION` 下新写入约 200~260ms 后才对查询可见，因此 `MilvusVectorStore` 会在每次写入 / 删除 / 改名后开启 1.5s 的「写入窗口」，窗口内的读取自动切换为 `STRONG`（等同步完成，保证写后立刻读到最新统计与列表），窗口结束后恢复 `SESSION` 快速读取。
- 类型改名：先按 `typeId` 查出带向量的全部切块，替换 `category` 后批量 `upsert` 回去（向量不变，不重新 embedding）。
- 业务层（Controller / Catalog / 前端）不感知存储实现；切换后端只改 `rag.milvus.enabled`。

**旧数据迁移**：当 Milvus 集合为空（`size()==0`）且本地存在 `rag.data-dir/chunks.json` 时，`LegacySnapshotImporter` 会在启动时把旧快照中的切块（含已算好的 1024 维向量、元信息、密级）原样导入 Milvus；集合已有数据则跳过，不会重复导入。知识类型仍由 `types.json` 维护。

## 持久化

- **切块与向量**：存于 Milvus（容器卷 `~/milvus/volumes`），`ai-service` 重启或换机器只要连同一个 Milvus 即可读到；删除/覆盖/改名都直接作用在集合上。
- **知识类型**：仍由 `rag.data-dir`（默认 `${user.home}/.ai-service/rag`，可用 `RAG_DATA_DIR` 覆盖）下的 `types.json` 维护；`chunks.json` 在 Milvus 模式下仅作为旧数据迁移来源保留，不再写入。
- **AI 客服会话**：存于 MySQL（库 `ai_customer_service`，容器 `AI-Customer-Service-Java`，宿主端口 3308；表 `ai_chat_session` / `ai_chat_message` 启动后首次使用自动建表），Redis（db 1）缓存会话历史与会话列表；问答降级、缓存失效策略见上文「会话记忆与持久化」。
- 回退到内存实现（`RAG_MILVUS_ENABLED=false`）时使用 `chunks.json` 快照。

## 约束与实现说明

- 向量固定 **1024 维 / COSINE**，落库前 L2 归一化；请求 embeddings **禁止传 `dimensions`**（bge-m3 非 Matryoshka 模型，传该参数会 400）。超长预检：本地 vLLM 模式（`vllm.embed.tokenize-supported=true`）调 `/tokenize` 得精确 token 数；默认的硅基流动模式无该端点，改为按字符数保守估算（超过 `rag.max-input-tokens=2048` 拒绝，直接插入整篇超长文档会被拒绝，请改用切块）。`rag.batch-size=8` 限制单次向量化条数，`/v1/rerank` 在客户端按每批 16 篇分批请求，兼容远端批量上限并避免本地模式 Metal OOM。
- 角色守卫：`AdminRoleFilter` 只负责校验 `X-User-Id` 并按路径调度策略链（`ChatAccessGuard` → `SessionViewGuard` → `AdminToolGuard`），守卫间互不耦合；访问范围值对象 `security/DocAccessScope` 统一「任意等级子集 / 收窄 / 成员判定」，`ChatAccessContextResolver` 负责从请求属性还原角色范围并按请求 `clearance` 收窄。
- 菜单与权限：`document-tool/sql/internal-tool-menu.sql`（内部工具分组 4 → RAG知识管理 18 / 按钮 25，仅授权 `ROLE_ADMIN` 与 `ROLE_MANAGER`）。

配置见 `application-vllm.yaml` 的 `vllm.chat.*`（`base-url` 默认 `http://127.0.0.1:8000`、`model` 默认 `qwen3.5-4b`、`temperature`、`max-tokens`、`enable-thinking`、`history-max-messages`）、`vllm.embed.*`（`base-url` 默认 `https://api.siliconflow.cn`、`model` 默认 `BAAI/bge-m3`、`rerank-model` 默认 `BAAI/bge-reranker-v2-m3`、`api-key` 取 `SILICONFLOW_API_KEY`、`tokenize-supported` 默认 `false`）与 `rag.*`（batch-size / top-k / score-threshold / categories / allowed-roles / data-dir / milvus.*）；对应环境变量 `VLLM_CHAT_BASE_URL`、`VLLM_CHAT_MODEL`、`VLLM_API_KEY`、`VLLM_CHAT_ENABLE_THINKING`、`VLLM_CHAT_HISTORY_MAX`、`SILICONFLOW_API_KEY`、`VLLM_EMBED_BASE_URL`、`VLLM_EMBED_MODEL`、`VLLM_RERANK_MODEL`、`VLLM_EMBED_TOKENIZE_SUPPORTED`。

检索阈值：`rag.score-threshold` 为初始默认值，可在「RAG 知识管理 → 检索阈值」中调整并持久化到 `rag.data-dir/retrieval-settings.json`（`RetrievalSettings`，重启自动恢复）；该阈值对 bge-m3 rerank 得分与未重排的向量相似度统一生效，检索测试与 AI 智能客服引用共用 `RetrievalService`，先按阈值过滤再取 `topK`。
`rag.milvus.*` 环境变量：`MILVUS_URI`（默认 `http://127.0.0.1:19530`）、`MILVUS_COLLECTION`（默认 `ai_knowledge_chunks`）、`MILVUS_DATABASE`、`MILVUS_TOKEN`、`MILVUS_DIMENSION`、`RAG_MILVUS_ENABLED`。
单测 `MilvusVectorStoreTests` 为集成测试：Milvus 可用时用临时集合（dim=4）验证写入/过滤/密级/改名/删除/跨客户端持久化并删除临时集合；不可用时自动跳过。

## MVC 分层与职责划分

ai-service 按标准 MVC 分层组织（根包 `com.rootbridge.zhixiang.aiservioce`）：

| 分层 | 包 | 职责 | 主要类 |
|---|---|---|---|
| 控制器（Controller） | `controller/` | 只做 HTTP 路由、请求 DTO 绑定、`ApiResponse` 封装与 SSE 传输适配，不含业务逻辑、不直接访问仓储 | `ChatController`、`ChatStreamEmitter`（SSE 适配器）、`KnowledgeController`、`KnowledgeTypeController`、`SessionRecordController`、`DashboardController` |
| 服务（Service） | `service/` | 全部业务规则与编排：检索、入库、对话轮次、会话管理、权限范围解析、阈值设置 | `ChatService`、`ChatConversationService`、`ChatSessionService`、`ChatCommandFactory`、`ChatInfoService`、`KnowledgeIndexService`、`KnowledgeSearchService`、`KnowledgeCatalogService`、`RetrievalService`、`SystemStatusService`、`RagContextBuilder`、`ChatPromptBuilder`、`KnowledgeReferenceService`、`EmbeddingService`、`RetrievalSettings` |
| 模型（Model） | `model/` + `model/dto/` | 领域实体与请求 DTO；请求体全部使用强类型 DTO，不再用 `Map<String, Object>` 手工取值 | `DataLevel`、`KnowledgeChunk`、`KnowledgeType`；`ChatRequest`、`KnowledgeIndexRequest`、`KnowledgeSearchRequest`、`KnowledgeTypeRequest`、`RetrievalSettingsRequest` 等 |
| 数据访问（Repository） | `repository/` | 向量库、知识类型、会话记忆、会话记录、工作台统计的持久化访问 | `VectorStore` / `MilvusVectorStore` / `InMemoryVectorStore`、`TypeRepository` / `InMemoryTypeRepository`、`ChatMemoryRepository`、`SessionRecordRepository`、`DashboardRepository`、`LegacySnapshotImporter` |
| 公共与基础设施 | `common/`、`security/`、`config/`、`client/` | 统一响应与异常处理、鉴权守卫与访问范围值对象、配置属性、外部模型客户端 | `ApiResponse`、`GlobalExceptionHandler`、`DocAccessScope`、`RequestGuard` 策略链、`VllmClient` |

- **值对象**：`security/DocAccessScope` 统一表达「任意等级子集 / 收窄 / 成员判定」，非法输入默认拒绝（fail closed），任意子集不会被「最高等级」层级推断放大。
- **策略模式**：`AdminRoleFilter` 只做身份入口校验与策略调度；`RequestGuard` 实现为 `ChatAccessGuard` / `SessionViewGuard` / `AdminToolGuard`。
- **统一检索接口**：`RetrievalService.search(..., DocAccessScope, ...)` 与 `VectorStore.search(..., List<DataLevel>)` 只保留等级集合一种检索语义，Milvus 下推 `level in [...]`。
- **依赖方向**：`controller → service → repository → model`，`service` 之间单向协作；`controller` 不出现 `repository` 引用，`repository` 不依赖 `controller` / `service` 业务类。
