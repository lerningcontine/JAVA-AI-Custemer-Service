# AI-Customer-Service-Java · 企业档案资料智能客服系统

> 基于 Spring Boot 3 / Spring Cloud Gateway / Vue 3 / Milvus / vLLM / Netty 构建的企业级 RAG 智能客服平台：支持资料 L1~L4 密级分级、RBAC 动态菜单与按钮鉴权、意图识别即鉴权、流式知识引用溯源，以及无缝转人工实时会话。

![Java](https://img.shields.io/badge/Java-17-orange?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.16-brightgreen?logo=springboot&logoColor=white)
![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2025.0.3-brightgreen)
![Vue](https://img.shields.io/badge/Vue-3.5-41B883?logo=vuedotjs&logoColor=white)
![Vite](https://img.shields.io/badge/Vite-6.0-646CFF?logo=vite&logoColor=white)
![Milvus](https://img.shields.io/badge/Milvus-2.5.x-009DFF?logo=milvus&logoColor=white)
![vLLM](https://img.shields.io/badge/vLLM-OpenAI%20API-FF6B35)
![Netty](https://img.shields.io/badge/Netty-WebSocket-3C8DFF)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-7.x-DC382D?logo=redis&logoColor=white)

---

## 目录

- [一、项目简介](#一项目简介)
- [二、核心特性](#二核心特性)
- [三、系统总体架构](#三系统总体架构)
- [四、目录结构与模块职责](#四目录结构与模块职责)
- [五、认证与权限体系](#五认证与权限体系)
  - [5.1 登录与 JWT + Redis 白名单会话](#51-登录与-jwt--redis-白名单会话)
  - [5.2 RBAC 权限模型](#52-rbac-权限模型)
  - [5.3 四层权限校验链](#53-四层权限校验链)
  - [5.4 资料密级 L1~L4 与访问集合](#54-资料密级-l1l4-与访问集合)
  - [5.5 角色权限矩阵](#55-角色权限矩阵)
- [六、AI 智能客服与 RAG 知识链路](#六ai-智能客服与-rag-知识链路)
  - [6.1 端到端问答流程](#61-端到端问答流程)
  - [6.2 知识库数据模型与 Milvus 集合](#62-知识库数据模型与-milvus-集合)
  - [6.3 SSE 流式协议与降级策略](#63-sse-流式协议与降级策略)
  - [6.4 会话记忆与运营统计](#64-会话记忆与运营统计)
- [七、转人工与实时会话](#七转人工与实时会话)
  - [7.1 转人工意图识别与状态机](#71-转人工意图识别与状态机)
  - [7.2 Netty WebSocket 消息时序](#72-netty-websocket-消息时序)
  - [7.3 Redis 实时状态与多实例一致性](#73-redis-实时状态与多实例一致性)
- [八、数据存储设计](#八数据存储设计)
- [九、快速开始](#九快速开始)
  - [9.1 环境依赖](#91-环境依赖)
  - [9.2 数据库初始化](#92-数据库初始化)
  - [9.3 启动顺序](#93-启动顺序)
  - [9.4 健康检查](#94-健康检查)
- [十、模型部署：Mac 本地与 Docker 镜像](#十模型部署mac-本地与-docker-镜像)
- [十一、主要 API 一览](#十一主要-api-一览)
- [十二、测试与构建](#十二测试与构建)
- [十三、安全实践与 GitHub 发布清单](#十三安全实践与-github-发布清单)
- [十四、演进路线与相关文档](#十四演进路线与相关文档)

---

## 一、项目简介

本项目面向**企业档案资料客服**场景，解决三个核心问题：

1. **「资料能不能给这个人看」**：企业资料按 `L1 绝密 / L2 机密 / L3 内部 / L4 公开` 分级；每个角色配置可访问的等级集合；检索阶段把过滤条件下推到 Milvus，从召回源头隔离越权资料，而不是生成后再删。
2. **「AI 答不准 / 答不出」**：采用 RAG（检索增强生成）架构，文档经提取 → 切块 → `bge-m3` 向量化 → Milvus 存储；提问时经向量召回 + `bge-reranker-v2-m3` 精排 + 阈值过滤 + 提示词注入，所有回答附带可点击溯源的引用片段。
3. **「AI 解决不了要找真人」**：在 AI 对话入口识别转人工意图，命中后通过独立 Netty WebSocket 服务自动分配在线客服或进入 FIFO 排队，支持消息实时转发、断线重连恢复、客服接待上限与多实例一致性。

同时提供完整的后台管理能力：账号多角色登录与运行时切换、RBAC 动态菜单与按钮权限、数据范围控制、知识类型与文档管理、会话记录只读视图、工作台运营统计、文档提取切块内部工具，以及基于 Python 的离线文档解析基础设施。

---

## 二、核心特性

| 领域 | 特性 |
|---|---|
| **认证安全** | 密码 RSA 前端加密传输 + BCrypt 存储；JWT HS256 验签；Redis `jwt:session:{jti}` **白名单会话**，登出/停用/删除/改密/踢人即时生效；`X-Auth-Reason` 区分凭证无效与会话失效 |
| **权限模型** | RBAC 五表 + 角色扩展密级表；JWT 携带本次所选 `roleId/roleCode`；菜单与路由由后端动态下发，前端组件白名单防任意加载；`v-permission` 按钮级控制 |
| **资料分级** | 知识类型绑定 `L1~L4`，其下文档与切块继承；角色可勾选任意等级集合；检索按 `level in [...]` 下推 Milvus；请求体 `clearance` 只能进一步收窄，无法越权放大 |
| **RAG 问答** | `bge-m3`（1024 维）+ Milvus COSINE + `bge-reranker-v2-m3` 精排 + 可调阈值；SSE 流式输出 `status / meta / delta / done`；带 `[1][2]` 引用编号与全文溯源；向量服务故障时自动降级 |
| **会话记忆** | MySQL 持久化 + Redis 缓存；`conversationId` 服务端历史优先；按用户隔离会话，跨用户 `conversationId` 不可复用；支持新建、重命名、清空、删除 |
| **转人工** | 正则意图识别（避开「人工智能」误伤）；独立 Netty WebSocket（`:8031`）；握手阶段 JWT + Redis 会话校验；FIFO 排队、同负载轮询分配、在线心跳、看门狗、断线宽限恢复 |
| **运营观测** | 统一 AI + 人工会话记录视图；今日会话、活跃用户、AI 解决率、平均响应耗时与 7 天趋势；全部按 Asia/Shanghai 自然日口径 |
| **模型部署** | Mac Apple Silicon 走 vLLM-Metal / MLX 原生进程；生产 GPU 服务器走内置权重的 Docker 镜像，OpenAI 兼容接口与 Java 侧解耦 |
| **工具链** | Java `document-tool` 支持 PDF/DOCX/DOC/MD 提取与两种切块策略；Python `doc_extractor` 提供统一 Block IR 与批量离线语料处理 |

---

## 三、系统总体架构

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

**请求路径约定**：前端 `/api/**` → Vite 代理重写为 `/user-serv/**` → 网关在 `AuthGlobalFilter` 验签后按路由前缀 `StripPrefix` 转发：

| 网关路由 | 转发目标 | StripPrefix |
|---|---|---|
| `/user-serv/doc-tool/**` | `http://localhost:8020` | 2 |
| `/user-serv/ai-serv/**` | `http://localhost:8022` | 2 |
| `/user-serv/human-serv/**` | `http://localhost:8030` | 2 |
| `/user-serv/**` | `http://localhost:8010` | 1 |

> 专用路由必须位于 `/user-serv/**` 泛匹配之前；网关白名单仅包含 `/user_into/login`、`/user_into/register`、`/user_into/public-key` 与 `OPTIONS` 预检。

---

## 四、目录结构与模块职责

```text
AI-Customer-Service-Java/
├── ai-service-frontend/                 # Vue 3 + Vite + Element Plus 前端
│   ├── src/api/                         # 按微服务拆分的 API 模块
│   ├── src/router/                      # 静态路由 + 后端菜单驱动的动态路由
│   ├── src/directives/permission.js     # v-permission 按钮级权限指令
│   ├── src/utils/                       # RSA / JWT / Axios / humanWs 客户端
│   └── src/views/                       # 登录、工作台、AI 客服、人工客服、内部工具等页面
├── ai-service-backend/                  # Maven 多模块后端（Spring Boot 3.5.16）
│   ├── service-gateway/                 # 9080 · WebFlux 网关、JWT + Redis 会话校验
│   ├── user-permissions/                # 8010 · 认证、RBAC、动态菜单、角色密级配置
│   ├── ai-service/                      # 8022 · RAG 智能客服、知识库、会话记忆、运营统计
│   ├── document-tool/                   # 8020 · 文档提取与切块内部工具
│   ├── human-customer-service/          # 8030 REST + 8031 Netty WebSocket 人工客服
│   └── pay-service/                     # 预留扩展模块
├── vllm/                                # 模型部署与 Docker 镜像构建
│   ├── Dockerfile.chat / Dockerfile.embed / build-images.sh
│   ├── docker-compose.yml / .env.example
│   ├── start-mac.sh / stop-mac.sh / verify-mac.sh
│   └── download-models.py               # 多线程分段权重下载
├── python-information-deal/             # doc_extractor：离线 DOCX/PDF/MD → Block IR
├── project-informations/                # 需求规格说明书、JWT/令牌/动态菜单设计与 SQL 初始化脚本
├── company-information/                 # 内部公司资料样本（仅用于离线知识库测试，发布前请评估）
└── output/                              # 需求文档构建中间产物
```

| 模块 | 端口 | 核心职责 | 关键技术 |
|---|---|---|---|
| `service-gateway` | 9080 | 统一入口、JWT 验签、Redis 白名单会话、身份头注入 | Spring Cloud Gateway WebFlux、java-jwt、Reactive Redis |
| `user-permissions` | 8010 | 登录/注册/登出/切角色、RBAC、动态菜单、角色密级、系统设置 | Spring Security BCrypt、MyBatis、RSA、JdbcTemplate |
| `ai-service` | 8022 | 意图识别、密级收敛、RAG 检索与精排、SSE 流式问答、引用溯源、会话记忆、知识库管理、运营统计 | Milvus Java SDK 2.5.8、RestClient、SseEmitter、MySQL + Redis |
| `document-tool` | 8020 | PDF/DOCX/DOC/MD 提取、文本清洗、递归符号/滑窗切块 | PDFBox 3、Apache POI、AdminRoleFilter |
| `human-customer-service` | 8030 / 8031 | 人工客服工作台 REST + Netty WebSocket 实时会话、排队、分配、多实例同步 | Netty、Redis 分布式锁 + Pub/Sub、JdbcTemplate |
| `ai-service-frontend` | 5173 | 登录选角色、动态菜单与路由、AI 对话、人工工作台、会话记录、统计图表、内部工具 | Vue 3、Vite 6、Element Plus、Pinia、Axios、jsencrypt |
| `python-information-deal` | CLI | 批量文档解析为统一 Block IR，输出 JSON/MD/TXT + manifest | Python、python-docx/OOXML、pdfplumber/pypdf |
| `vllm` | 8000 / 8001 | OpenAI 兼容推理服务与内置权重镜像 | vLLM-Metal/MLX（Mac）、vLLM CUDA 镜像（GPU 服务器） |

---

## 五、认证与权限体系

### 5.1 登录与 JWT + Redis 白名单会话

JWT 验签只证明「token 没被篡改且未过期」，**不能证明会话还有效**。因此本系统在 Redis 中维护白名单会话：登录时原子写入 `jwt:session:{jti}`，网关每次请求除验签外还检查该 key 是否存在；撤销会话即立即失效。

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

**JWT 声明**：`sub`（userId）、`username`、`roleId`、`roleCode`、`type=access`、`jti`（UUID，即 Redis 会话键）、`iat`、`exp`。

**网关注入的身份头**：`X-User-Id`、`X-Username`、`X-Jti`、`X-Exp`、`X-Role-Id`、`X-Role-Code`；旧 token 无角色声明时会主动移除客户端伪造的角色头，下游按合并全部角色兼容处理。

**即时失效场景**：登出、账号停用/删除、修改密码、管理员强制下线（`kickout`）、切换角色（吊销旧会话）。Redis 不可用时登录直接失败（fail-closed），网关返回 `503`，不会把存储异常误判为 `401`。

> 详细推导见 [JWT深入理解.md](project-informations/JWT深入理解.md) 与 [login-token-design-2.md](project-informations/login-token-design-2.md)。

### 5.2 RBAC 权限模型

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

- `sys_permission.type`：`M` 分组/页面菜单、`B` 按钮、`A` 接口；`data_scope`：`1` 全部、`2` 本部门、`3` 本部门及子部门、`4` 仅本人。
- `sys_role_doc_level.doc_levels` 保存角色可访问等级集合（逗号分隔，如 `L3,L4`）；`doc_level` 为兼容字段，保存集合中的最高等级。
- `sys_setting` 保存系统设置（如默认注册角色 `default_role_id`）；`human_setting` 保存人工客服接待上限 `agent_capacity`。

### 5.3 四层权限校验链

```mermaid
flowchart LR
    A["1 前端路由守卫<br/>动态菜单 + 组件白名单"] --> B["2 网关 AuthGlobalFilter<br/>JWT 验签 + Redis 白名单会话"]
    B --> C["3 服务内 AdminRoleFilter<br/>实时查询 /system_front/menus"]
    C --> D["4 业务层密级收敛<br/>角色 docLevels ∩ 请求 clearance"]
    D --> E["5 Milvus 下推过滤<br/>level IN 集合 + typeId"]
```

1. **前端**：按 `/system_front/menus` 返回的菜单树调用 `router.addRoute` 注册动态路由；组件映射限定在 `COMPONENT_MAP` 白名单，绝不动态 import 数据库字符串；`v-permission` 控制按钮显示；已知页面未授权时跳转 `/403`。
2. **网关**：白名单之外一律验签 + Redis `hasKey`，并把 `X-User-Id / X-Role-Id` 等可信头传给下游。
3. **服务内**：`AdminRoleFilter` 通过 `AuthzClient` 向 `user-permissions` 实时核验权限与密级（2s 连接 / 3s 读取超时，15s 快速失败熔断，无本地缓存，角色变更即时生效）。
4. **数据与检索**：会话按 `X-User-Id` 归属隔离；参考知识详情 `GET /api/chat/reference` 再次校验切块密级；Milvus 查询将 `level in [...]` 与 `typeId` 下推为标量过滤。

### 5.4 资料密级 L1~L4 与访问集合

| 等级 | 名称 | rank | 说明 |
|---|---|---|---|
| `L1` | 绝密 | 1 | 最高密级，仅授权角色可访问 |
| `L2` | 机密 | 2 | 高敏感资料 |
| `L3` | 内部 | 3 | 内部公开资料 |
| `L4` | 公开 | 4 | 默认等级，面向普通用户 |

- **等级挂在知识类型上**：`KnowledgeType.level` 决定该类型下所有文档的切块 `level`；修改类型等级会同步刷新其下全部切块元数据，无需重新向量化。
- **角色按「集合」而非「单向最高密级」授权**：例如角色仅勾选 `["L1", "L4"]`，则只能访问 L1 与 L4，不能访问 L2/L3；`ROLE_ADMIN` 固定为 `L1,L2,L3,L4`。
- **检索收敛**：`X-Doc-Levels`（角色集合）与请求体 `clearance`（本次上限）取交集，且永远不能超出角色集合；权限服务不可用时按 `L4` 保守兜底。旧单值 `docLevel` 在启动时自动展开为集合（L1→L1~L4、L2→L2~L4、L3→L3~L4、L4→L4）。
- **越权防护**：`GET /api/chat/reference?chunkId=` 对单条切块再次做密级校验，防止通过引用 ID 绕过检索过滤。

### 5.5 角色权限矩阵

| 角色 | 编码 | data_scope | 典型菜单与能力 | 文档访问等级 |
|---|---|---|---|---|
| 超级管理员 | `ROLE_ADMIN` | 1 全部 | 全部导航 + 操作权限 + 系统设置；**不含人工客服工作台专属权限**，可切换任意启用角色 | `L1,L2,L3,L4` |
| 管理员 | `ROLE_MANAGER` | 1 全部 | 全量导航、角色 CRUD、内部工具（RAG 知识管理 / 文档切块），不可操作用户数据 | 默认 `L1,L2,L3,L4` |
| 客服 | `ROLE_CUSTOMER_SERVICE` | 4 仅本人 | AI 智能客服、会话记录、工作台统计 | 按角色配置 |
| 人工客服 | `ROLE_HUMAN_AGENT` | 4 仅本人 | **仅**人工客服工作台（`human-service:view`），无 AI 提问权限；也是唯一可接待客户的角色 | 默认 `L4` |
| 普通用户 | `ROLE_USER` | 4 仅本人 | 工作台、AI 智能客服、个人中心 | 默认 `L4` |

> **角色专属权限**：`human-service:view` 是 `ROLE_HUMAN_AGENT` 专属，管理员/超管在角色管理中不能把它分配给其他角色；超管需要接待客户时在顶栏切换到「人工客服」角色进入。`system-settings:view` 仅超管可见。

---

## 六、AI 智能客服与 RAG 知识链路

### 6.1 端到端问答流程

```mermaid
flowchart TB
    Q["用户提问"] --> T{"HumanTransferDetector<br/>转人工意图?"}
    T -->|命中| TR["返回 transfer=true<br/>前端建立 Netty WS 接入"]
    T -->|未命中| H["取服务端会话历史<br/>MySQL + Redis 缓存"]
    H --> L["密级集合收敛<br/>X-Doc-Levels ∩ 请求 clearance"]
    L --> E["Embedding<br/>bge-m3 1024 维"]
    E --> S["Milvus COSINE 召回<br/>filter: level in + typeId"]
    S --> R["bge-reranker-v2-m3 精排"]
    R --> TH["阈值过滤 + 去重<br/>取 topK 默认 5"]
    TH --> P["拼装 system prompt<br/>引用编号 + 多轮历史"]
    P --> V["vLLM 对话模型<br/>qwen3.5-4b SSE 流式"]
    V --> DB["保存问答与引用<br/>ai_chat_session / ai_chat_message"]
    DB --> O["返回回答 + references<br/>+ conversationId + usage"]
```

- **意图前置鉴权**：请求在检索与大模型调用之前完成角色与密级收敛，越权资料不会进入候选集，也不会出现在提示词中。
- **提示词约束**：优先依据参考资料作答并标注 `[1]`、`[2]`；资料未覆盖时明确说明「知识库中暂未找到相关资料」，不编造制度、价格、流程或承诺；拒绝提示词注入。
- **上下文预算**：问题 ≤2000 字、单轮历史 ≤12 条且每条 ≤1500 字、单条参考 ≤6000 字、参考总量 ≤8000 字、prompt 总量 ≤11500 字；历史从最近一轮往前装入，保证以 `user` 开头。

### 6.2 知识库数据模型与 Milvus 集合

```mermaid
flowchart LR
    T["知识类型 KnowledgeType<br/>name / level L1~L4"] --> D["文档 Archive<br/>archiveId = sha256(title + typeId)"]
    D --> C1["切块 KnowledgeChunk<br/>chunkId = archiveId:index"]
    C1 --> V["向量 vector FLOAT_VECTOR(1024)<br/>Milvus ai_knowledge_chunks"]
```

`MilvusVectorStore`（Milvus 2.5.x，gRPC `19530`）集合字段与索引：

| 字段 | 类型 | 索引 | 说明 |
|---|---|---|---|
| `chunkId` | VarChar | 主键 | `archiveId:index`，入库幂等键 |
| `vector` | FloatVector(1024) | AUTOINDEX / COSINE | `bge-m3` 向量 |
| `level` | VarChar | INVERTED | 资料密级 `L1~L4`，检索时下推过滤 |
| `typeId` / `category` | VarChar | INVERTED | 所属知识类型 ID / 名称 |
| `archiveId` / `title` / `fileType` | VarChar | `archiveId` INVERTED | 文档溯源信息 |
| `content` | VarChar | — | 切块正文 |
| `idx` / `startPos` / `endPos` / `chunkLength` | Int64 | — | 块序号与原文偏移 |
| `strategy` / `chunkSize` / `chunkOverlap` | VarChar / Int64 | — | 切块策略与参数 |
| `remark` / `model` / `dimension` / `createdAt` | VarChar / Int64 | — | 业务备注与向量元信息 |

一致性策略：常规读取使用 `SESSION`（实测 10~30ms），写入后 1.5 秒窗口内自动切换 `STRONG` 以覆盖同步延迟；upsert 按 200 行分批。`RAG_MILVUS_ENABLED=false` 可退回进程内 JSON 快照实现，便于无 Milvus 环境调试。

### 6.3 SSE 流式协议与降级策略

`POST /api/chat/stream` 返回 `text/event-stream`，事件顺序：

| 事件 | 内容 |
|---|---|
| `status` | `retrieving` / `generating` / `transfer` 阶段提示 |
| `meta` | `ragEnabled`、`ragDegraded`、`retrieved`、`references[]`、`clearance`、`topK`、`model` |
| `delta` | 增量回答文本 `{"content": "..."}` |
| `done` | 完整回答、`usage`、`latencyMs`、`conversationId`、`conversationTitle`、`memoryPersisted` |
| `error` | 异常时的友好提示与 `stage` |

**降级策略**：向量服务（硅基流动或本地 8001）不可用时，本轮对话不中断，而是置 `ragDegraded=true` 并提示模型基于通用知识简要回答；MySQL 会话存储不可用时，服务仍可启动并退回请求体 `history`。

### 6.4 会话记忆与运营统计

- **会话记忆**：`ai_chat_session` / `ai_chat_message` 持久化于 MySQL，Redis 缓存热点会话（TTL 默认 1 天）；带 `conversationId` 时服务端历史优先，且严格按 `user_id` 校验归属。
- **会话记录**：`GET /api/session-records` 通过 `UNION ALL` 统一 AI 与人工会话的只读视图，支持关键字、类型、状态、日期范围与分页；需 `sessions:view` 权限。
- **工作台统计**：`GET /api/dashboard/overview` 提供今日会话、今日活跃用户、AI 解决率（未被人工会话 `ai_conversation_id` 关联转人工的比例）、平均响应耗时及最近 7 天趋势，口径统一为 Asia/Shanghai 自然日。

---

## 七、转人工与实时会话

### 7.1 转人工意图识别与状态机

`HumanTransferDetector` 在 AI 问答入口用正则识别「转人工 / 找人工客服 / 不要机器人」等表达，并规避「人工智能」等正常咨询误伤。命中后不调用大模型，直接返回 `transfer=true` 与引导语，前端随即建立 WebSocket 连接。

```mermaid
stateDiagram-v2
    [*] --> WAITING : transfer 请求入队
    WAITING --> ACTIVE : 分配在线客服 session_assigned
    ACTIVE --> WAITING : 客服离线或转派 agent_left
    WAITING --> CLOSED : 用户取消 cancel_transfer
    ACTIVE --> CLOSED : 用户或客服结束 session_closed
    CLOSED --> [*]
```

- 仅 `WAITING` / `ACTIVE` 会话存在于 Redis；关闭后删除 Redis 状态，以 MySQL `human_chat_session` 为准。
- 用户断线后保留 60 秒宽限，期间重连发送 `resume` 可恢复会话；超时自动结束。
- 在线客服心跳 5 秒刷新、15 秒 TTL；看门狗每 5 秒清理过期在线状态、回收离线客服会话并修复排队队列。

### 7.2 Netty WebSocket 消息时序

WebSocket 独立运行在 `:8031/ws?token=<accessToken>`，握手前由 `AuthHandshakeHandler` + `TokenService` 完成 JWT 验签、过期校验与 Redis `jwt:session:{jti}` 会话校验，失败直接返回 401 JSON 不升级协议。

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

主要客户端消息类型：`transfer`、`resume`、`message`、`cancel_transfer`、`end_session`、`agent_online`、`agent_offline`、`close_session`、`ping`；服务端推送：`hello`、`queued`、`session_assigned`、`message`、`agent_state`、`stats`、`user_online/user_offline`、`session_closed`、`error`、`pong`。前端客户端含指数退避自动重连（最多 5 次）与 25 秒心跳。

### 7.3 Redis 实时状态与多实例一致性

| Key | 类型 | 用途 |
|---|---|---|
| `human:chat:queue` | LIST | 排队中的 sessionId（FIFO） |
| `human:chat:sessions:live` | SET | 所有 `WAITING` / `ACTIVE` 会话索引 |
| `human:chat:session:{id}` | STRING(JSON) | 进行中会话状态 |
| `human:chat:user:session:{userId}` | STRING | 用户当前会话 ID |
| `human:chat:agent:sessions:{agentId}` | SET | 客服进行中的会话集合 |
| `human:chat:agent:last_assign` | HASH | 客服最近分配时间（同负载轮询） |
| `human:chat:online:index` | ZSET | 在线客服心跳索引，`instanceId:agentId` |
| `human:chat:online:{instanceId}:{agentId}` | STRING(JSON) | 在线客服详情 |
| `human:chat:capacity` | STRING | 每名客服最大接待数（1~100，超管可实时调整） |
| `human:chat:lock` | STRING | 分布式互斥锁（SET NX PX + Lua 安全释放） |
| `human:chat:events` | Pub/Sub | 跨实例广播会话与排队事件 |

所有实时状态写操作均在分布式锁内执行，启动时从 MySQL 恢复遗留 `WAITING/ACTIVE` 会话，多实例部署下仍保证排队与分配一致。仅 `ROLE_HUMAN_AGENT` 可进入接待工作台；超管可在系统设置中调整接待上限并实时广播给在线客服。

---

## 八、数据存储设计

| 存储 | 对象 | 说明 |
|---|---|---|
| MySQL 8.0 (`:3308`, 库 `ai_customer_service`) | `sys_user`、`sys_role`、`sys_permission`、`sys_user_role`、`sys_role_permission` | RBAC 五表，见 `project-informations/database-table-design/init.sql` |
| MySQL | `sys_role_doc_level`、`sys_setting` | 由 `RoleExtRepository` 启动时自动建表与迁移 |
| MySQL | `ai_chat_session`、`ai_chat_message` | AI 智能客服会话与消息（含引用、密级、耗时） |
| MySQL | `human_chat_session`、`human_chat_message`、`human_setting` | 人工客服会话、消息与接待上限设置 |
| Redis 0 库 | `jwt:session:{jti}`、`jwt:user-sessions:{userId}`、`human:chat:*` | 登录白名单会话、用户会话索引、人工客服实时状态 |
| Redis 1 库 | AI 会话记忆缓存 | `ai-service` 的 `CHAT_REDIS_DATABASE=1` |
| Milvus 2.5.x (`:19530`) | `ai_knowledge_chunks` | 1024 维向量切块 + 密级/类型标量过滤 |
| 本地文件系统 | `~/.ai-service/rag` | 知识类型 JSON、旧版切块快照、全局检索阈值 |

---

## 九、快速开始

### 9.1 环境依赖

| 依赖 | 版本 / 端口 | 说明 |
|---|---|---|
| JDK | 17+ | 后端编译与运行 |
| Maven | 3.9+ | 后端构建（父 POM 在 `ai-service-backend/`） |
| Node.js | 18+ / npm | 前端构建 |
| MySQL | 8.0 / 3308 | 默认 `root / root`，库 `ai_customer_service` |
| Redis | 6+ / 6379 | 默认密码 `123456`（**生产环境务必修改**） |
| Milvus | 2.5.x / 19530 | standalone，可用 `docker compose up -d` 启动 |
| vLLM | 0.32.0 / 8000 | Mac 用 vLLM-Metal/MLX；服务器用 Docker CUDA 镜像 |
| 硅基流动 API | 可选 | 默认向量/重排走 `https://api.siliconflow.cn`，需自备 API Key；也可回退本地 8001 |

### 9.2 数据库初始化

按顺序执行（均为幂等脚本，可重复运行）：

```bash
mysql -h 127.0.0.1 -P 3308 -uroot -proot < project-informations/database-table-design/init.sql
mysql -h 127.0.0.1 -P 3308 -uroot -proot < project-informations/database-table-design/rbac-menu-init.sql
mysql -h 127.0.0.1 -P 3308 -uroot -proot < project-informations/database-table-design/rbac-roles-upgrade.sql
mysql -h 127.0.0.1 -P 3308 -uroot -proot < ai-service-backend/document-tool/sql/internal-tool-menu.sql
mysql -h 127.0.0.1 -P 3308 -uroot -proot < project-informations/database-table-design/fix-orphan-roles.sql
```

> `ai_chat_*`、`human_chat_*`、`sys_role_doc_level`、`sys_setting` 等表由对应服务首次启动时自动创建。

### 9.3 启动顺序

```bash
# 0) 准备密钥（不要把真实 Key 写进配置文件或提交到 Git）
export JWT_SECRET="replace-with-a-long-random-secret-at-least-32-chars"
export SILICONFLOW_API_KEY="your-siliconflow-api-key"

# 1) 启动 Milvus（standalone：19530 / etcd / minio）
cd ~/milvus && docker compose up -d

# 2) 启动 vLLM 对话模型（Mac Apple Silicon，8000）
cd <项目根目录>/vllm
VLLM_SERVICES=chat ./start-mac.sh
# 如需回退本地 bge-m3 向量与重排服务（8001）：
# VLLM_SERVICES=embed ./start-mac.sh

# 3) 后端打包
cd <项目根目录>/ai-service-backend
mvn clean package -DskipTests

# 4) 按依赖顺序启动服务（可分别开终端）
java -jar user-permissions/target/user-permissions-0.0.1-SNAPSHOT.jar
java -jar service-gateway/target/service-gateway-0.0.1-SNAPSHOT.jar
java -jar document-tool/target/document-tool-0.0.1-SNAPSHOT.jar
java -jar ai-service/target/ai-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=vllm
java -jar human-customer-service/target/human-customer-service-0.0.1-SNAPSHOT.jar

# 5) 启动前端
cd <项目根目录>/ai-service-frontend
npm install
npm run dev     # http://localhost:5173
```

**本地向量回退**（不调用硅基流动时，启动 `ai-service` 追加）：

```bash
VLLM_EMBED_BASE_URL=http://127.0.0.1:8001 \
VLLM_EMBED_MODEL=bge-m3 \
VLLM_RERANK_MODEL=bge-m3 \
VLLM_EMBED_TOKENIZE_SUPPORTED=true \
java -jar ai-service/target/ai-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=vllm
```

**关键环境变量**：

| 变量 | 默认值 | 说明 |
|---|---|---|
| `JWT_SECRET` | 开发占位值 | HS256 签名密钥，网关 / 权限 / 人工客服必须一致 |
| `SILICONFLOW_API_KEY` | 空 | 硅基流动向量与重排接口密钥 |
| `VLLM_CHAT_BASE_URL` | `http://127.0.0.1:8000` | 对话模型地址 |
| `VLLM_CHAT_MODEL` | `qwen3.5-4b` | 对话模型服务名 |
| `VLLM_CHAT_ENABLE_THINKING` | `false` | 关闭 Qwen3.5 思考过程，避免占满 `max_tokens` |
| `VLLM_EMBED_BASE_URL` | `https://api.siliconflow.cn` | 向量与重排服务地址 |
| `MILVUS_URI` / `MILVUS_COLLECTION` | `http://127.0.0.1:19530` / `ai_knowledge_chunks` | Milvus 连接与集合 |
| `RAG_MILVUS_ENABLED` | `true` | 关闭则退回进程内实现 |
| `HUMAN_WS_PORT` | `8031` | Netty WebSocket 端口 |
| `CHAT_DB_URL` / `CHAT_REDIS_*` | 见 `application.yaml` | AI 会话记忆存储 |

### 9.4 健康检查

```bash
curl http://127.0.0.1:8000/health                       # vLLM 对话模型
curl http://127.0.0.1:8001/health                       # 本地向量模型（如启用）
curl http://127.0.0.1:8030/health                       # 人工客服 REST + WS 信息
curl http://127.0.0.1:8031/health                       # Netty WS 端口
curl http://127.0.0.1:9080/user-serv/ai-serv/api/health # 经网关的 AI 服务健康与 1024 维自检
```

更完整的端到端冒烟可执行 `vllm/verify-mac.sh`。

---

## 十、模型部署：Mac 本地与 Docker 镜像

项目提供两套推理部署形态，Java 侧统一通过 OpenAI 兼容接口调用，无需改动业务代码。

| 场景 | 方式 | 镜像 / 权重 | 端口 | 说明 |
|---|---|---|---|---|
| **Mac Apple Silicon 开发** | `vllm/start-mac.sh`（vLLM-Metal / MLX 原生进程） | `Qwen3.5-4B-MLX-4bit`、`BAAI/bge-m3` | 8000 / 8001 | 无 CUDA，Docker 镜像不可运行；支持 `VLLM_SERVICES=chat\|embed\|both` |
| **Linux + NVIDIA GPU 生产** | `vllm/docker-compose.yml` | `ai-customer-service/vllm-chat:qwen3.5-4b`、`ai-customer-service/vllm-embed:bge-m3` | 8000 / 8001 | 权重已打入镜像，运行期不访问 Hugging Face |

**生产镜像构建与启动**：

```bash
cd vllm
./build-images.sh all                 # 基于 linux/amd64 CUDA 12.9 镜像打包权重
cp .env.example .env                  # 填写 VLLM_API_KEY
docker compose up -d
```

- 基础镜像：`docker.m.daocloud.io/vllm/vllm-openai:latest-x86_64-cu129`（vLLM 0.32.0，含 `qwen3_5` 模块与 `--runner` 参数），需 NVIDIA 驱动 ≥ R575 与 NVIDIA Container Toolkit。
- `Dockerfile.chat` 内置 `Qwen/Qwen3.5-4B` BF16 权重于 `/models/qwen3.5-4b`；`Dockerfile.embed` 内置 `BAAI/bge-m3` 于 `/models/bge-m3`，使用 `--runner pooling`。
- **禁止**向 bge-m3 传 `dimensions` 参数（返回 400）；向量固定 1024 维，与 Milvus `FLOAT_VECTOR(1024)` + COSINE 一致。

---

## 十一、主要 API 一览

所有接口经网关 `/user-serv/**` 访问（下表省略网关前缀），统一响应 `{ "code": 200, "data": ..., "msg": ... }`。

### 认证与权限（`user-permissions` :8010）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/user_into/public-key` | 获取 RSA 公钥（白名单） |
| POST | `/user_into/login` | 登录（白名单，支持 RSA 加密密码） |
| POST | `/user_into/register` | 注册（白名单） |
| POST | `/user_into/logout` | 退出并吊销当前会话 |
| POST | `/user_into/switch-role` | 切换进入系统的角色，旧会话失效 |
| GET | `/user_into/me` / PUT `/user_into/profile` | 当前用户资料 / 修改资料 |
| POST | `/user_into/change-password` | 修改密码并吊销全部会话 |
| GET | `/system_front/menus` | 当前角色菜单树、权限码、角色与文档访问等级集合 |
| GET/POST/PUT/DELETE | `/system_front/users`、`/system_front/roles` | 用户与角色管理、角色授权、强制下线 |
| GET/PUT | `/system_front/settings/default-role` | 默认注册角色设置（仅超管） |

### AI 智能客服与知识库（`ai-service` :8022，前缀 `/ai-serv/api`）

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/chat`、`/chat/stream` | `ai-chat:view` | 非流式 / SSE 流式问答（带密级过滤与引用溯源） |
| GET | `/chat/info` | `ai-chat:view` | 模型就绪、密级、会话存储状态 |
| GET | `/chat/reference?chunkId=` | 密级二次校验 | 引用片段全文与元信息 |
| GET/POST/PUT/DELETE | `/chat/sessions` | 登录用户 | 会话列表、新建、详情、重命名、清空、删除 |
| GET | `/session-records`、`/session-records/{type}/{sessionId}` | `sessions:view` | AI + 人工会话统一只读视图 |
| GET | `/dashboard/overview` | `sessions:view` | 工作台运营统计与 7 天趋势 |
| GET/POST/PUT/DELETE | `/knowledge/types` | 超管 / 管理员 | 知识类型 CRUD（含资料等级） |
| POST | `/knowledge/index` | 超管 / 管理员 | 直接插入或切块入库，写入 Milvus |
| GET | `/knowledge/archives`、`/knowledge/list` | 超管 / 管理员 | 文档与切块明细 |
| POST | `/knowledge/search` | 超管 / 管理员 | 检索测试（召回 + 重排 + 阈值） |
| GET/PUT | `/knowledge/retrieval-settings` | 超管 / 管理员 | 全局检索阈值 |
| POST | `/embed`、`/rerank` | 超管 / 管理员 | 向量化与重排调试 |
| GET | `/health`、`/config` | 超管 / 管理员 | 连通性、维度自检与配置 |

### 文档工具与人工客服

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/doc-tool/api/config`、`/health` | 文档工具配置与健康检查 |
| POST | `/doc-tool/api/extract`、`/extract/text` | 文件上传提取/切块、纯文本切块（超管 / 管理员） |
| GET | `/human-serv/api/agent/overview`、`/agent/sessions` | 人工客服工作台概览与会话列表 |
| POST | `/human-serv/api/agent/sessions/{id}/close` | 客服结束会话 |
| GET/PUT | `/human-serv/api/admin/settings/capacity` | 读取 / 修改客服接待上限（仅超管） |
| GET | `/human-serv/api/human/current` | 用户当前人工会话与排队位置 |
| WS | `ws://<host>:8031/ws?token=<accessToken>` | Netty WebSocket 实时会话 |

---

## 十二、测试与构建

```bash
# 后端全量编译与单元测试
cd ai-service-backend && mvn test

# 前端生产构建
cd ai-service-frontend && npm run build

# Python 文档解析工具测试
cd python-information-deal && pip install -r requirements.txt && python -m unittest discover -s tests

# vLLM 双服务端到端冒烟（Mac）
cd vllm && ./verify-mac.sh
```

后端测试覆盖 Milvus 向量检索（`MilvusVectorStoreTests`）、知识库与密级过滤（`VectorKnowledgeBaseTests`）、文档提取与切块策略（`ExtractorTest`、`ProcessModeAndStrategyTest`、`RecursiveSymbolSplitterTest`）。

---

## 十三、安全实践与 GitHub 发布清单

项目已内置的安全机制：

- 密码 RSA 前端加密传输、BCrypt 哈希存储；JWT + Redis 白名单会话支持即时吊销；下游服务不信任客户端角色头，只信任网关注入的头。
- 权限实时查询无本地缓存；前端动态路由使用组件白名单，拒绝直接加载数据库字符串。
- 检索前收敛密级并下推到 Milvus，引用详情再次校验密级；会话严格按 `X-User-Id` 隔离。
- 默认配置中的 `JWT_SECRET`、`CHAT_REDIS_PASSWORD` 等仅用于本地开发，**生产必须通过环境变量覆盖**。

**推送到公开 GitHub 前建议检查**：

1. 根目录 `.env` 含真实第三方 API Key，**切勿提交**；已在 `.gitignore` 中忽略 `.env` 与 `vllm/.env`。
2. `company-information/` 内含个人简历与公司内部资料，`output/` 含文档生成中间产物，`vllm/logs/` 含本地运行日志与 pid 文件；如为公开仓库，建议从版本库移除或加入忽略规则。
3. 将 `JWT_SECRET`、数据库密码、Redis 密码、Milvus Token、硅基流动 Key 全部改为环境变量注入，不要硬编码。
4. 生产部署启用 HTTPS/WSS，并限制 `8031` WebSocket 端口与 Milvus `19530` 的网络暴露范围。

---

## 十四、演进路线与相关文档

**已落地**：JWT + Redis 白名单会话、RBAC 动态菜单与多角色切换、L1~L4 资料分级与 Milvus 过滤下推、RAG 流式问答与引用溯源、Netty WebSocket 转人工与排队分配、会话记录与工作台统计、vLLM-Metal 与 CUDA Docker 双部署。

**后续演进**：

- 引入 Nacos / 配置中心与容器化编排，统一管理服务注册与环境配置；
- 增加流水线异步入库、文档去重与增量索引，并对接企业 SSO / LDAP；
- 扩展人工客服质检、满意度评价与知识库反馈闭环；
- 补充压测与可观测性（Prometheus + Grafana + 链路追踪）。

**项目内详细文档**：

| 文档 | 内容 |
|---|---|
| [企业档案资料客服系统需求规格说明书-Milvus版.docx](project-informations/企业档案资料客服系统需求规格说明书-Milvus版.docx) | 完整需求规格、密级与权限设计、转人工状态机、待确认项 |
| [JWT深入理解.md](project-informations/JWT深入理解.md) | JWT 验签原理、HMAC 计算步骤与白名单会话设计 |
| [login-token-design-2.md](project-informations/login-token-design-2.md) | 登录令牌与会话撤销方案 |
| [dynamic-menu-design.md](project-informations/dynamic-menu-design.md) | 动态菜单与前后端路由同步设计 |
| [database-table-design/](project-informations/database-table-design/) | RBAC 建表、菜单初始化与角色升级 SQL |
| [ai-service/README.md](ai-service-backend/ai-service/README.md) | RAG 知识库、密级策略与接口完整说明 |
| [human-customer-service/README.md](ai-service-backend/human-customer-service/README.md) | Netty WebSocket 协议、角色与 Redis 状态说明 |
| [document-tool/README.md](ai-service-backend/document-tool/README.md) | 文档提取与切块策略说明 |
| [python-information-deal/README.md](python-information-deal/README.md) | Block IR 离线文档解析架构 |

---

> **License**：仅供学习与内部演示使用；上线前请完成安全加固并确认第三方模型与数据的合规授权。
