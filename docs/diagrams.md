# 项目图表源码（Mermaid）

> 本文件是 README 中图片的唯一数据源。修改后执行 `python3 docs/render_diagrams.py` 重新生成 `docs/images/` 下的 PNG/SVG。


## 01-system-architecture · 系统总体架构

```mermaid
flowchart TB
    subgraph FE["前端层 · Vue 3 + Vite + Element Plus (:5173)"]
        UI["登录 / 选角色 / 动态菜单 / AI 智能客服<br/>人工客服工作台 / 会话记录 / 运营统计 / 内部工具"]
    end

    subgraph GW["统一入口 · Spring Cloud Gateway (:9080)"]
        FILTER["AuthGlobalFilter<br/>JWT HS256 验签 + Redis 白名单会话<br/>注入 X-User-Id / X-Role-Id / X-Jti"]
    end

    subgraph SVC["业务微服务"]
        UP["user-permissions :8010<br/>登录注册 / RBAC / 动态菜单<br/>RSA 密钥 / 会话管理"]
        AI["ai-service :8022<br/>RAG 问答 / SSE / 知识库<br/>会话记忆 / 运营统计"]
        DOC["document-tool :8020<br/>PDF/DOCX/MD 提取与切块"]
        HUM["human-customer-service<br/>REST :8030 / Netty WS :8031<br/>排队 / 分配 / 实时转发"]
        PAY["pay-service<br/>预留扩展模块"]
    end

    subgraph DATA["数据层"]
        MYSQL[("MySQL 8.0 :3308<br/>RBAC / 会话 / 设置")]
        REDIS[("Redis :6379<br/>JWT 会话 / 人工排队 / 缓存")]
        MILVUS[("Milvus 2.5.x :19530<br/>向量切块 + 密级过滤")]
        FILES[("本地 RAG 快照<br/>类型 JSON / 检索阈值")]
    end

    subgraph INFRA["模型与推理层"]
        VLLM["vLLM OpenAI 兼容接口<br/>Mac: vLLM-Metal/MLX :8000<br/>GPU 服务器: Docker 镜像"]
        CLOUD["硅基流动 SiliconFlow<br/>BAAI/bge-m3 向量<br/>bge-reranker-v2-m3 重排"]
        PY["Python doc_extractor<br/>Block IR 离线解析"]
    end

    UI -->|"HTTP /api → /user-serv"| FILTER
    FILTER --> UP
    FILTER --> AI
    FILTER --> DOC
    FILTER --> HUM
    UI -.->|"ws://host:8031/ws?token="| HUM

    UP --> MYSQL
    UP --> REDIS
    AI --> MYSQL
    AI --> REDIS
    AI --> MILVUS
    AI --> FILES
    AI --> VLLM
    AI --> CLOUD
    AI -->|"实时核验权限与密级"| UP
    DOC -->|"角色核验"| UP
    HUM --> MYSQL
    HUM --> REDIS
    HUM -->|"角色核验"| UP
    HUM -.->|"Redis Pub/Sub 多实例同步"| REDIS
    PY -.->|"离线语料预处理"| FILES
```


## 02-login-jwt-sequence · 登录与 JWT + Redis 白名单会话时序

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户浏览器
    participant G as 网关 9080
    participant P as user-permissions 8010
    participant R as Redis 6379
    participant M as MySQL 3308

    U->>P: GET /user_into/public-key 获取 RSA 公钥
    U->>G: POST /user-serv/user_into/login RSA 加密密码
    G->>P: 白名单放行并转发
    P->>M: 查询用户 + BCrypt 校验密码
    P->>R: Lua 原子写入 jwt:session:{jti} 与用户 ZSET 索引
    P-->>U: 返回 accessToken + 角色列表
    alt 账号拥有多个角色
        U->>G: POST /user_into/switch-role?roleId=
        G->>P: 转发切换角色
        P->>R: 删除旧会话并创建新会话
        P-->>U: 返回含 roleId/roleCode 的新 JWT
    end
    U->>G: 业务请求 Authorization Bearer JWT
    G->>G: HMAC-SHA256 重算签名并比对
    G->>R: hasKey jwt:session:{jti}
    alt 会话存在
        G->>P: 注入 X-User-Id / X-Role-Id / X-Jti / X-Exp 后转发
    else 会话不存在
        G-->>U: 401 SESSION_EXPIRED
    end
    U->>G: POST /user_into/logout
    G->>P: 转发退出登录
    P->>R: 删除当前会话与索引
```


## 03-rbac-er · RBAC 权限模型 ER

```mermaid
erDiagram
    SYS_USER ||--o{ SYS_USER_ROLE : "拥有"
    SYS_ROLE ||--o{ SYS_USER_ROLE : "被分配"
    SYS_ROLE ||--o{ SYS_ROLE_PERMISSION : "绑定"
    SYS_PERMISSION ||--o{ SYS_ROLE_PERMISSION : "被绑定"
    SYS_ROLE ||--o| SYS_ROLE_DOC_LEVEL : "配置密级"

    SYS_USER {
        bigint id PK
        varchar username UK
        varchar password_hash
        tinyint status
        tinyint is_deleted
    }
    SYS_ROLE {
        bigint id PK
        varchar role_code UK
        varchar role_name
        tinyint data_scope
        tinyint status
    }
    SYS_PERMISSION {
        bigint id PK
        bigint parent_id
        varchar perm_code
        char type
        varchar path
        varchar component
    }
    SYS_USER_ROLE {
        bigint id PK
        bigint user_id FK
        bigint role_id FK
    }
    SYS_ROLE_PERMISSION {
        bigint id PK
        bigint role_id FK
        bigint perm_id FK
    }
    SYS_ROLE_DOC_LEVEL {
        bigint role_id PK
        varchar doc_level
        varchar doc_levels
    }
```


## 04-permission-chain · 四层权限校验链

```mermaid
flowchart TB
    A["1 前端路由守卫<br/>动态菜单 + 组件白名单"] --> B["2 网关 AuthGlobalFilter<br/>JWT 验签 + Redis 白名单会话"]
    B --> C["3 服务内 AdminRoleFilter<br/>实时查询 /system_front/menus"]
    C --> D["4 业务层密级收敛<br/>docLevels ∩ clearance"]
    D --> E["5 Milvus 下推过滤<br/>level IN + typeId"]
```

## 05-rag-chat-flow · RAG 端到端问答流程

```mermaid
flowchart TB
    Q["用户提问"] --> T{"HumanTransferDetector<br/>转人工意图?"}
    T -->|命中| TR["返回 transfer=true<br/>前端建立 Netty WS 接入"]
    T -->|未命中| H["取服务端会话历史<br/>MySQL + Redis 缓存"]
    H --> L["密级集合收敛<br/>X-Doc-Levels ∩ clearance"]
    L --> E["Embedding<br/>bge-m3 1024 维"]
    E --> S["Milvus COSINE 召回<br/>filter: level IN + typeId"]
    S --> R["bge-reranker-v2-m3 精排"]
    R --> TH["阈值过滤 + 去重<br/>topK 默认 5"]
    TH --> P["拼装 system prompt<br/>引用编号 + 多轮历史"]
    P --> V["vLLM 对话模型<br/>qwen3.5-4b SSE 流式"]
    V --> DB["保存问答与引用<br/>ai_chat_session / ai_chat_message"]
    DB --> O["返回回答 + references<br/>+ conversationId + usage"]
```

## 06-knowledge-model · 知识库数据模型与 Milvus 集合

```mermaid
flowchart TB
    T["知识类型 KnowledgeType<br/>name / level L1~L4"] --> D["文档 Archive<br/>archiveId = sha256(title + typeId)"]
    D --> C1["切块 KnowledgeChunk<br/>chunkId = archiveId:index"]
    C1 --> V["向量 vector FLOAT_VECTOR(1024)<br/>Milvus ai_knowledge_chunks"]
```


## 07-human-transfer-state · 转人工会话状态机

```mermaid
stateDiagram-v2
    [*] --> WAITING : transfer 请求入队
    WAITING --> ACTIVE : 分配在线客服 session_assigned
    ACTIVE --> WAITING : 客服离线或转派 agent_left
    WAITING --> CLOSED : 用户取消 cancel_transfer
    ACTIVE --> CLOSED : 用户或客服结束 session_closed
    CLOSED --> [*]
```


## 08-websocket-sequence · Netty WebSocket 消息时序

```mermaid
sequenceDiagram
    autonumber
    participant C as 客户浏览器
    participant A as ai-service 8022
    participant W as Netty WS 8031
    participant R as Redis human:chat:*
    participant AG as 人工客服工作台

    C->>A: POST /api/chat/stream 输入转人工
    A-->>C: SSE meta / done transfer=true
    C->>W: ws 握手携带 token
    W->>W: JWT 验签 + Redis 会话 + 角色校验
    C->>W: type=transfer
    W->>R: 分布式锁内入队并写会话状态
    W-->>C: queued 排队位置
    AG->>W: type=agent_online 客服上线
    W->>R: 按接待上限与最近分配时间选客服
    W-->>C: session_assigned
    W-->>AG: session_assigned
    C->>W: type=message
    W->>R: 落库并发布 Pub/Sub 事件
    W-->>AG: message
    AG->>W: type=message
    W-->>C: message
    AG->>W: type=close_session
    W->>R: 状态 CLOSED 并落 MySQL
    W-->>C: session_closed
```
