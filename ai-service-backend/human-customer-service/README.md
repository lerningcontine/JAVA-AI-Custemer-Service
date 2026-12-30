# human-customer-service（人工客服实时接入服务 · Netty WebSocket）

当用户在 AI 智能客服中输入「转人工 / 人工客服 / 真人」等意图时，`ai-service` 返回 `transfer=true`；前端随即通过本服务的 **Netty WebSocket（8031）** 发起 `transfer`，服务端在有在线人工客服时**自动分配**并通知双方，否则进入**排队队列**，客服上线或会话释放后自动接入。

- REST：`8030`，经网关 `/user-serv/human-serv/**`（`StripPrefix=2`）转发
- WebSocket：`ws://<host>:8031/ws?token=<accessToken>`（独立 Netty 端口，不走网关）
- 数据库：MySQL `ai_customer_service`（容器 `AI-Customer-Service-Java`，端口 3308，root/root）
- 依赖：Redis `127.0.0.1:6379`（校验登录会话 `jwt:session:{jti}`）；`user-permissions`（8010，查询角色）

## 启动

```bash
# 1) 打包（父 pom 已包含本模块）
cd ai-service-backend/human-customer-service
mvn -q package -DskipTests

# 2) 启动（默认 8030 REST + 8031 WS）
java -jar target/human-customer-service-0.0.1-SNAPSHOT.jar
# 可选：HUMAN_WS_PORT=8031 覆盖 WS 端口

# 3) 网关 service-gateway 路由（application.yaml，必须放在 /user-serv/** 泛匹配之前）
#    /user-serv/human-serv/api/agent/overview -> StripPrefix=2 -> http://localhost:8030/api/agent/overview
```

健康检查：

```bash
curl http://127.0.0.1:8030/health   # {"status":"UP","service":"human-customer-service","wsPort":8031,"wsPath":"/ws"}
curl http://127.0.0.1:8031/health   # {"service":"human-customer-service","status":"UP"}
```

## 角色与权限

| 项 | 内容 |
|---|---|
| 角色 | `sys_role.id=5` `ROLE_HUMAN_AGENT` 人工客服 |
| 授权 | 仅 `human-service:view`（人工客服工作台，`sys_permission.id=13`）；**不授予 `ai-chat:view`**：人工客服账号只负责在「人工客服工作台」接收和回复客户消息，不作为 AI 提问入口 |
| 测试账号 | `agent_test` / `123456`（昵称「人工客服小助手」，`uid=2137705717300379648`） |
| 可接待角色 | `human.agent-roles` 默认 `ROLE_HUMAN_AGENT, ROLE_ADMIN, ROLE_CUSTOMER_SERVICE, ROLE_MANAGER`（管理员/客服主管也可作为客服上线，且管理员可查看全部会话） |

登录后前端按权限动态注册菜单，`ROLE_HUMAN_AGENT` 没有 `dashboard:view` 与 `ai-chat:view`，登录成功（单角色不弹角色选择）后路由守卫自动落到唯一有权限的菜单 `/human-service`（人工客服工作台），侧边栏只显示「人工客服工作台」，进入页面即建立 WebSocket 自动上线接待。直接输入 `/ai-chat` 会显示 403 无权限页。

> **人工客服账号禁止使用 AI 智能客服**：除菜单/路由不开放外，`ai-service` 的 `AdminRoleFilter` 对 `/api/chat/**` 按**本次所选角色**（`X-Role-Id`，缺省合并全部角色）校验 `ai-chat:view` 权限，没有该权限时返回 `403 {"code":403,"msg":"当前角色无权使用 AI 智能客服（人工客服账号请前往「人工客服工作台」接待客户）"}`；权限服务不可用时按 token 的 `X-Role-Code` 兜底（`ROLE_HUMAN_AGENT` 仍拒绝）。管理员以 `ROLE_HUMAN_AGENT` 角色进入时同样不能问 AI、只能到工作台接待。

> 一个账号可被超级管理员分配多个角色；登录后按**本次所选角色**（JWT 的 `roleId`/`roleCode`，网关注入为 `X-Role-Id`/`X-Role-Code`）计算菜单与权限。同一账号若同时拥有 `ROLE_USER` 与 `ROLE_HUMAN_AGENT`，以 `ROLE_USER` 进入时可以使用 AI 智能客服但不能再上线接待（客服接口 403、WS `canAgent=false`）；以 `ROLE_HUMAN_AGENT` 进入时只能使用人工客服工作台、不能问 AI；`ROLE_ADMIN` 默认可切换到任意角色。

### 鉴权链路

- **WS 握手**（`AuthHandshakeHandler`）：校验 `/ws?token=` 的 JWT（HS256、`typ=access`）+ Redis `jwt:session:{jti}` 有效 + 调用 `AuthzClient.isAgent(userId, roleId)` 确认**所选角色**在 `human.agent-roles` 内；失败直接返回 `401 {"code":401,"msg":"..."}` 并关闭，不进入协议升级。通过后把 `userId/username/roleId/roleCode` 写入 Channel attr（`WsAttrs`）。
- **REST**（`HumanChatController`）：读取网关注入的 `X-User-Id` 与 `X-Role-Id`；客服接口要求**所选角色**在 `human.agent-roles` 内，否则 `403`；未登录（无网关身份头）`401`；普通用户可访问 `/api/human/**` 但只能读写自己的会话；管理员判定同样基于所选角色。
- `AuthzClient` 通过 `GET {authz-base-url}/system_front/menus` 查角色（带 `X-User-Id`，有角色时带 `X-Role-Id`），缓存 key 为 `userId:roleId`，带 30s 缓存与 15s 失败熔断（2s 连接 / 3s 读取超时）；切换角色后不同 `roleId` 不会串用缓存。

## WebSocket 协议（JSON 文本帧）

地址：`ws://<host>:8031/ws?token=<accessToken>`（客户端每 25s 发 `ping`，服务端 90s 读空闲自动断开）。

### 客户端 → 服务端

| type | 字段 | 说明 |
|---|---|---|
| `ping` | — | 心跳，返回 `pong` |
| `transfer` | `question`, `aiConversationId?` | 用户发起转人工；已有 ACTIVE 会话则恢复，已有 WAITING 会话则重发排队位次 |
| `resume` | `sessionId?` | 断线重连后恢复当前会话（缺省取用户当前会话） |
| `message` | `content`, `sessionId?` | 用户发消息（不带 sessionId）；客服发消息必须带 `sessionId` |
| `cancel_transfer` | — | 用户取消排队/结束当前会话（reason=已取消转人工） |
| `end_session` | — | 用户结束人工服务 |
| `agent_online` | — | 客服上线，进入可分配池并触发排队分配 |
| `agent_offline` | — | 客服下线，进行中的会话转给其他在线客服或退回队列 |
| `close_session` | `sessionId` | 客服结束指定会话（要求为归属客服） |

### 服务端 → 客户端

| type | 关键字段 | 说明 |
|---|---|---|
| `hello` | `userId,name,canAgent,onlineAgents,waitingCount` | 连接建立 |
| `pong` | `ts` | 心跳响应 |
| `queued` | `sessionId,position,waitingCount,onlineAgents,message` | 当前无可用客服，进入排队及位次 |
| `agent_joined` | `sessionId,agent{id,name},status,acceptedAt,messages[]` | 用户侧：客服已接入（含系统消息 + 客服首句 + 历史） |
| `session_assigned` | `session,messages[],transferred?` | 客服侧：新会话分配/转接给自己；`messages` 为合并历史（先 AI 历史 `from=ai/user` 带 `aiHistory=true`，后人工会话消息，首条重复提问自动去重） |
| `agent_left` | `sessionId,sessionStatus,message` | 客服离线/转接中，用户侧状态变更 |
| `agent_transferred` | `sessionId,agent{...}` | 会话已转给其他客服 |
| `session_resumed` | `session,messages[],transferred?` | 用户重连 `resume` 后恢复 ACTIVE 会话 |
| `message` | `id,sessionId,from(user/agent),senderId,senderName,content,createdAt,time` | 聊天消息（双方都会收到自己和对方的回声） |
| `session_closed` | `sessionId,by(user/agent/system),reason,agentName?,closedAt` | 会话结束（用户/客服/系统） |
| `stats` | `onlineAgents,waitingCount,myActiveCount,capacity` | 客服侧实时统计 |
| `agent_state` | `online,onlineAgents,waitingCount,capacity` | 客服上线/下线结果 |
| `user_offline` | `sessionId,graceSeconds,message` | 用户断线，等待重连（默认宽限 60s） |
| `user_online` | `sessionId,message` | 用户重连成功 |
| `error` | `code?,message` | 错误提示 |

## 分配与排队规则（`HumanChatHub`）

- **在线客服** = 已建立 WS 连接且已发送 `agent_online` 且角色在 `human.agent-roles` 内。
- **自动分配**：优先选择当前 ACTIVE 会话数最少且未达 `human.agent-capacity`（默认 3）的在线客服；负载相同取最久未被分配的客服。
- **等待队列**：无可用客服时按 FIFO 排队（`position` 从 1 开始）；客服上线、会话结束/取消时自动触发分配，并广播最新位次。
- **客服离线/断线**：进行中会话优先转给其他在线客服（`agent_transferred`）；无人可接则退回队列（`agent_left` + `queued`）。
- **用户断线**：WAITING 会话立即结束；ACTIVE 会话保留 `human.user-offline-close-seconds`（默认 60s）宽限期，期间 `resume` 可恢复，超时自动结束。
- **重启**：启动时把遗留的 WAITING/ACTIVE 会话统一标记为 CLOSED（`ended_by=system`），避免脏会话被再次分配。

## REST 接口

统一返回 `{"code":200,"data":...,"msg":"..."}`；错误码：400 参数错误、401 未登录、403 无权限、404 不存在、503 权限服务不可用。

| 方法 | 路径 | 调用方 | 说明 |
|---|---|---|---|
| GET | `/health` | 任意 | 健康检查 |
| GET | `/api/agent/overview` | 客服 | 工作台概览：`agentId/agentName/onlineAgents/waitingCount/myActiveCount/online/capacity/todayServed/wsPort` |
| GET | `/api/agent/sessions` | 客服 | 我的会话列表（最近 50 条）+ `overview` |
| GET | `/api/agent/sessions/{sessionId}/messages` | 客服（本人或管理员） | 会话详情 `{session,messages}`；非归属返回 403。`messages` 合并了转人工前的 AI 历史（同库 `ai_chat_message`，按 `ai_conversation_id` 读取：用户提问 `from=user`、AI 回复 `from=ai`，均带 `aiHistory=true`）+ 人工会话消息（见 `HumanChatRepository.listAiHistory` / `HumanChatHub.mergedHistoryForAgent`） |
| POST | `/api/agent/sessions/{sessionId}/close` | 客服（归属客服本人） | 结束会话（WebSocket 断开时的 HTTP 兜底） |
| GET | `/api/human/current` | 用户 | 当前人工会话 `{session,messages,position,onlineAgents,waitingCount}` |
| GET | `/api/human/sessions/{sessionId}/messages` | 用户（本人） | 用户的指定会话消息（用于刷新/恢复） |

网关访问前缀：`/user-serv/human-serv` + 上表路径。

## 数据表（自动建表）

- `human_chat_session`：`id`（`hs`+32hex）、`user_id`、`user_name`、`agent_id`、`agent_name`、`ai_conversation_id`（AI 问答会话 ID）、`status`（`WAITING`/`ACTIVE`/`CLOSED`）、`question`、`last_message`、`message_count`、`ended_by`、`created_at`、`accepted_at`、`closed_at`、`updated_at`。
- `human_chat_message`：`id` 自增、`session_id`、`sender_role`（`user`/`agent`/`system`）、`sender_id`、`sender_name`、`content`、`created_at`。

每次 `transfer` 建会话、接入时写入系统消息与客服欢迎语、双方每条消息、结束原因均实时落库。

## 配置（`application.yaml`）

```yaml
server:
  port: 8030
spring:
  datasource:
    url: jdbc:mysql://localhost:3308/ai_customer_service?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
    username: root
    password: root
  data:
    redis: { host: localhost, port: 6379, password: "123456", database: 0 }
jwt:
  secret: dev-only-change-me-please-32chars
human:
  netty:
    port: ${HUMAN_WS_PORT:8031}
    path: /ws
  agent-capacity: 3                      # 每名客服最多同时接待的会话数
  user-offline-close-seconds: 60         # 用户断线后会话保留秒数
  authz-base-url: http://127.0.0.1:8010
  agent-roles: [ROLE_HUMAN_AGENT, ROLE_ADMIN, ROLE_CUSTOMER_SERVICE, ROLE_MANAGER]
```

Netty 线程模型：`NioEventLoopGroup`（boss=1 + worker=默认）负责 IO，业务处理放在独立的 `DefaultEventExecutorGroup(8)`，JDBC 落库不阻塞 IO 线程；pipeline 为 `HttpServerCodec → HttpObjectAggregator → AuthHandshakeHandler → WebSocketServerProtocolHandler(checkStartsWith=true) → IdleStateHandler(90s) → WebSocketFrameHandler`。

> 注意：`WebSocketServerProtocolHandler` 必须开启 `checkStartsWith`，否则 `/ws?token=...` 的 query 会使路径精确匹配失败，握手无响应（已在 `NettyWsServer` 中通过 `WebSocketServerProtocolConfig.newBuilder().checkStartsWith(true)` 处理）。

## 前端配合（`ai-service-frontend`）

- `src/utils/humanWs.js`：`createHumanWsClient` 自动重连（最多 5 次指数退避）、25s `ping` 心跳，连接地址默认 `ws://<location.hostname>:8031/ws?token=<accessToken>`，可用 `VITE_HUMAN_WS_URL` 覆盖。
- `src/views/ai-chat/index.vue`：识别到 `transfer=true` 或点击输入区「转人工」时自动打开「人工客服」抽屉并 `transfer`，展示排队位次/客服接入/消息聊天/结束会话/取消排队/返回 AI 对话；顶部「人工客服」按钮带未读角标；页面加载时 `resume` 恢复未结束会话。
- `src/views/human-service/index.vue`：人工客服工作台——在线开关、WS 连接状态、统计卡（在线客服/排队等待/我的进行中/今日已服务）、我的会话列表、聊天区（消息收发、快捷回复、结束会话）。
- 路由守卫：无 `dashboard:view` 权限的角色登录后默认落到第一个有权限的菜单。

## 快速自测

```bash
# 1) 登录（表单，encrypted=false 时明文密码）
curl -X POST http://127.0.0.1:9080/user-serv/user_into/login \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  --data-urlencode username=agent_test --data-urlencode password=123456 --data-urlencode encrypted=false

# 2) 客服工作台接口（带 Bearer token）
curl http://127.0.0.1:9080/user-serv/human-serv/api/agent/overview -H "Authorization: Bearer <agentToken>"

# 3) WS（Node 22 内置 WebSocket）
#    const ws = new WebSocket('ws://127.0.0.1:8031/ws?token=<agentToken>')
#    ws.onopen -> send({"type":"agent_online"})
#    用户端 send({"type":"transfer","question":"转人工"}) -> 用户收 agent_joined，客服收 session_assigned
```
