# ai-service-frontend

Vue 3 + Vite + Element Plus 前端（开发端口 5173，`/api` 代理到网关 `http://localhost:9080` 并重写为 `/user-serv`）。

## 启动

```bash
npm install
npm run dev     # http://localhost:5173
npm run build
```

## 账号多角色：登录选择角色 & 运行时切换角色

一个账号可被超级管理员分配**多个角色**（`sys_user_role`），登录成功后若账号拥有多个角色，则先选择以哪个角色进入系统；进入系统后顶栏显示当前角色，并可随时切换角色。

### 角色模型

- JWT 新增 `roleId` / `roleCode` 声明，代表**本次进入系统所选角色**；后端菜单、权限、数据范围均按该角色计算（旧 token 无此声明时按该用户全部角色合并兼容）。
- `ROLE_ADMIN`（超级管理员）默认拥有全部启用权限，且可切换到任意启用角色；普通账号只能切换到已分配给自己的角色。**例外**：「人工客服工作台」（`human-service:view`）为人工客服角色专属，超管默认权限中不包含（侧边栏与工作台快捷入口均不显示，直接访问 `/human-service` 跳 403），需要接待时切换到「人工客服」角色即可进入。
- 未分配任何角色的账号无法登录（403「账号未分配角色，请联系管理员」）。
- 角色可由超级管理员 / 管理员在「角色管理」中新增与配置（菜单权限、文档访问密级），见下文「角色管理（超级管理员 / 管理员）」。

### 登录 / 切换流程

1. `POST /user_into/login` 成功后返回 `{ accessToken, userId, username, nickname, roleId, roleCode, roleName, roles: [{ roleId, roleCode, roleName, description, dataScope }] }`。
2. 若 `roles.length > 1`，登录页弹出「选择进入系统的角色」对话框（不可点遮罩/关闭按钮关闭，需明确选择或退出登录）：
   - 每个角色卡片可直接以该角色进入；默认角色（列表第一个，按 `sort_order`）可直接进入。
   - 选择非默认角色时调用 `POST /user_into/switch-role?roleId=` 换取新 token（新会话建立后吊销旧会话），再进入系统。
3. 进入后按所选角色动态注册菜单与路由；无 `dashboard:view` 权限的角色自动落到第一个有权限的菜单。
4. 顶栏显示当前角色徽标（`el-tag`）；头像菜单 →「切换角色」（仅多角色账号可见）→ 选择后整页刷新 `/dashboard`，重新拉取新角色菜单。
5. 退出登录会调用 `authApi.logout()` 吊销服务端会话并清空 Pinia / 动态路由，避免复用旧角色菜单。

### 系统设置（仅超级管理员）

- 菜单：超管登录 →「系统设置」（`/system-settings`，`system-settings:view`，仅 `ROLE_ADMIN` 角色可见，其他角色访问跳 403）。
- 功能一：修改「每名客服最多同时接待客户数」（默认 10，范围 1~100）；保存调用 `PUT /api/human-serv/api/admin/settings/capacity` → 后端持久化到 `human_setting` 并向在线客服实时广播新 `capacity`，同时立即尝试把排队客户分配给有余额的客服。
- 功能二：修改「默认创建账户的角色」——新用户在登录页自助注册、或管理员在「用户管理」新增用户但未指定角色时自动绑定的角色。默认 `普通用户（ROLE_USER）`，选项来自 `GET /system_front/roles`，保存调用 `PUT /system_front/settings/default-role`（body `{ roleId }`，持久化到 `sys_setting` 键 `default_role_id`，立即生效）。超级管理员、管理员以及含角色专属权限（人工客服工作台 / 内部工具 / 系统设置）的角色不可设为默认角色，前后端都会过滤/校验；角色被删除或停用时回退配置文件 `default.role-id`。用户管理页「新增用户」弹窗的角色默认选中项也读取该设置。
- 人工客服工作台顶部副标题与统计区读取 `overview.capacity` 显示当前生效值；统计卡共三张：第一张「待处理用户数」（= 排队等待 + 我的进行中）、「我的进行中」、「今日已服务」；全局排队人数不再单独成卡（避免与待处理用户数重复），仅在工作台空会话占位提示中显示。

### 角色管理（超级管理员 / 管理员）

- 菜单：登陆后 → 系统管理 →「角色管理」（`/role-manage`，`role:list`，`ROLE_ADMIN` 与 `ROLE_MANAGER` 均默认拥有；新增/编辑/删除按钮分别需 `role:add` / `role:edit` / `role:delete`）。
- 页面能力（`src/views/role-manage/index.vue`）：
  - **角色列表**：角色名称、编码、类型（内置/自定义）、描述、数据范围、**文档访问密级**、菜单权限数、用户数、状态；内置角色标记「内置」。
  - **新增角色**：角色名称、角色编码（`ROLE_` 开头，大写字母/数字/下划线，2~30 位，创建后不可改）、描述、数据范围（1 全部数据 / 4 仅本人数据）、状态、文档访问密级、菜单权限树。
  - **编辑角色**：内置角色可改名称/描述/数据范围/文档密级/菜单权限，但不可停用、不可改编码、不可删除；**超级管理员角色固定拥有全部启用权限与 L1 密级，编辑/删除按钮禁用**；自定义角色可改全部字段并被删除（需无启用用户绑定、且不是默认角色）。
  - **删除角色**：仅自定义角色，且该角色下没有未删除用户、未被设为默认角色。
- **文档访问密级**（L1 绝密 / L2 机密 / L3 内部 / L4 公开，默认 L4）：该角色在「AI 智能客服」中可检索资料的密级上限；L1 可访问 L1~L4，L2 可访问 L2~L4，依此类推。保存后 `/system_front/menus` 的 `docLevel` 实时变化，AI 服务按当前所选角色的 `docLevel` 收敛检索范围（请求里的 `clearance` 只能下调不能上调）。
- **角色专属权限**：权限树节点带 `exclusiveRoles` 标记，界面显示「专属：xxx」并禁用勾选，后端保存时同样拒绝：人工客服工作台仅 `ROLE_HUMAN_AGENT`；内部工具（文档提取切块 / RAG 知识库及其按钮）仅 `ROLE_ADMIN` / `ROLE_MANAGER`；系统设置仅 `ROLE_ADMIN`。
- 接口（`user-permissions`，经网关 `/user-serv`）：
  - `GET /system_front/roles`：全部角色（含停用），字段 `roleId / roleCode / roleName / description / dataScope / docLevel / permIds / builtin / userCount / status / sortOrder`（用户管理页只展示 `status=0` 的角色）。
  - `GET /system_front/permissions`：权限树（分组 → 菜单 → 按钮，节点含 `exclusiveRoles`）。
  - `POST /system_front/roles`、`PUT /system_front/roles/{id}`、`DELETE /system_front/roles/{id}`。
  - `GET/PUT /system_front/settings/default-role`。
- 数据：`sys_role_doc_level(role_id, doc_level)`、`sys_setting(setting_key, setting_value)` 由后端启动时自动建表（`RoleExtRepository`）；内置角色默认密级：`ROLE_ADMIN` / `ROLE_MANAGER` 为 `L1`，其余 `L4`。菜单权限绑定写入 `sys_role_permission`（分组节点无需绑定，菜单接口自动补齐）。
- 生效时机：权限、菜单、密级均由服务端实时查询（`/system_front/menus` 与 AI 权限校验不做缓存），保存后已登录用户刷新/重新进入页面或发起对话即按新配置生效。

### 超管分配角色（用户管理页）

- 路径：超管登录 →「用户管理」→ 新增/编辑用户 →「角色」多选框（可多选，选项来自 `GET /system_front/roles`）。
- 保存时：新增用户可传 `roleIds` 数组；编辑用户若角色集合有变化，调用 `PUT /system_front/users/{id}/roles`（body `{ roleIds: [...] }`，覆盖式分配，需要 `user:edit` 权限），成功后该用户现有登录会话全部吊销，需重新登录。
- 列表「角色」列以多标签展示该用户全部角色。操作者不能移除自己的 `ROLE_ADMIN`。

### 前端本地存储

| 键 | 说明 |
|---|---|
| `ai-cs-token` | 当前 accessToken（含所选角色 claim） |
| `ai-cs-user` | `{ userId, username, nickname, roleId, roleCode, roleName, roles }` |
| `ai-cs-remember-username` | 记住的登录账号 |

> 旧版「身份槽位」相关键（`ai-cs-profiles`、`ai-cs-auth:*`、`ai-cs-remember-username:*`、sessionStorage `ai-cs-slot`）会在启动时由 `cleanupLegacySlots()` 自动清除，无需手动迁移。

### 人工客服在会话内直接对话（不弹小窗）& 暂停 AI

`views/ai-chat/index.vue` 中转人工后不再弹出抽屉，人工客服会话直接在主会话中继续：

- 人工客服消息以「人工客服会话 · 客服名」分隔条**内联追加在当前 AI 会话的消息列表之后**（客户消息靠右、客服消息靠左带「人工客服」标签、系统提示居中），AI 历史回复仍保留在同一消息流中可见；
- 连接/排队阶段输入区显示「正在等待人工客服接入（排队第 N 位）」及「取消排队」，不渲染 AI 输入框；客服接入后输入区切换为人工客服输入（「发送」「结束人工服务」），并显示「人工客服 X 已接入，AI 助手已关闭」；
- 标题状态标签变为「AI 已暂停」，隐藏快捷提问；人工服务期间禁止切换会话 / 新建 / 清空；
- `sendMessage` / `retryMessage` 等所有发往 AI 的入口都会拦截，提示人工客服服务中；
- 人工服务结束（`session_closed`）后显示结束提示并自动恢复 AI 输入框；取消排队直接恢复 AI 对话；
- 刷新或重新进入页面时 `restoreHumanSession` 自动定位到发起转人工的那条 AI 会话并恢复内联人工会话（排队/服务中）状态。

### 人工客服工作台可见 AI 历史

`views/human-service/index.vue` 展示后端返回的合并历史：转人工前客户与 AI 的问答（`from=user` 的提问、`from=ai` 的 AI 回复，带 `aiHistory=true`）以灰色虚线气泡「AI 助手（接入前历史）」显示在人工会话之前，随后是系统接入提示、客服问候与人工客服往来消息。

### 人工客服新会话 / 新消息提醒（避免漏接）

`views/human-service/index.vue` 在客服收到 `session_assigned`（新客户接入 / 会话转接）或客户在非当前会话发来 `message` 时，会同时给出多种提醒：

- **常驻弹窗**（`ElNotification`，`duration: 0`）：标题「新客户接入：客户名 / 会话转接：客户名 / 客户新消息：客户名」，正文含客户咨询或消息内容（最多 80 字）与操作提示；**点击弹窗直接切换到该会话**并关闭弹窗；同一会话的新提醒会替换旧弹窗；
- **提示音**（Web Audio 合成，无需音频文件）：新会话 `叮-咚`、新消息两声短促；顶栏「提示音 / 静音」开关，状态持久化在 `localStorage['ai-cs-agent-sound']`（默认开启），页面任意点击/按键后解锁音频上下文；
- **桌面通知**（浏览器 Notification API）：顶栏「开启桌面通知」按钮请求授权（被浏览器禁用时按钮置灰提示），页面不在前台（切标签页/最小化/窗口失焦）时弹出系统通知，点击聚焦窗口并打开对应会话；
- **标签页标题闪烁**：页面不在前台时标题在「【新客户接入：…】/原标签名」间切换，回到页面（focus / visibilitychange）自动停止；
- **会话列表未读标识**：非当前会话的客户消息累计未读数，会话项显示红色未读角标、「新 N」标签、左侧红条与呼吸动画；点击（或弹窗点击）进入会话后未读清零、弹窗关闭。当前无进行中会话时新分配会自动切换并聚焦到该会话，但仍会弹出提醒与提示音。

### AI 对话消息自动滚动到最新

`views/ai-chat/index.vue` 的对话区（含 AI 流式回答与内联人工客服消息）会自动跟随最新消息：

- 布局修复：`.chat-panel .el-card__body` 设为受限高度的纵向 flex（`flex:1; min-height:0; padding:0; overflow:hidden`），`.message-list` 设 `flex:1; min-height:0; overflow-y:auto`，滚动真正发生在消息列表内部（此前滚动发生在卡片正文、脚本设置 `.message-list.scrollTop` 无效，表现为「消息不动」）；
- 发送消息 / 切换会话 / 加载会话记录 / 刷新后恢复会话时强制滚到底部；AI 流式输出（`delta`）与人工客服新消息到达时，若用户本来就在底部附近（距底 ≤ 80px）则自动跟随；
- 用户手动上翻查看历史时暂停跟随，右下角出现「回到底部 / 有新消息，回到底部」悬浮按钮，点击回到最新；滚回底部附近自动恢复跟随；
- 空会话（引导页）不滚动且垂直居中展示。

### 回车发送消息（兼容中文输入法）

三处消息输入框统一使用 `src/utils/keyboard.js` 的 `createEnterSender()`：

- 单独按 **Enter** 发送消息；**Shift + Enter / Alt + Enter** 换行；Ctrl / Cmd + Enter 兼容旧习惯也可发送；
- 中文等输入法组合输入（选词/候选）期间按 Enter 只确认候选词、不发送：判断 `isComposing` / `keyCode === 229` / `key === 'Process'`，并结合 `compositionstart` / `compositionend`（结束组字后 60ms 内忽略 Enter，规避 Safari 的派发顺序）；
- 覆盖位置：`views/ai-chat/index.vue` 的 AI 对话输入框与人工客服输入框、`views/human-service/index.vue` 的客服回复输入框；输入框占位文案已更新为「Enter 发送，Shift + Enter 换行」。

### 个人中心（所有登录角色可用）

- 入口：顶栏头像下拉「个人中心」→ `/profile`。该页为**内置静态路由**（`router/index.js` 的 `Layout` 子路由），不依赖 RBAC 菜单权限：即使角色没有 `profile:view`（如 `ROLE_HUMAN_AGENT` 仅有 `human-service:view`），也能正常打开，不再跳 403。
- 菜单中配置了 `profile:view` 的角色（超管 / 管理员 / 客服 / 普通用户）侧边栏仍能看到「系统管理 → 个人中心」；动态路由生成时会跳过 `profile/index`，避免与静态路由重复注册。
- 数据来自后端真实接口，不再依赖登录响应 `LoginResponse`（其只含 id / username / nickname / 角色）：
  - `GET  /user_into/me`：当前登录用户资料（id 以字符串返回避免雪花 ID 精度丢失，含 username / nickname / realName / email / phone / deptId / status / createdAt / lastLoginTime，不返回密码）。
  - `PUT  /user_into/profile`：修改本人 `nickname`（必填，≤30 字）/ `realName` / `email` / `phone`，选填项传空串表示清空（写 NULL）；邮箱、手机号格式非法返回 `code=400`，与其它账号冲突返回 HTTP 409；保存成功后同步刷新 Pinia 与 localStorage 中的昵称。
  - `POST /user_into/change-password`：原密码 + 新密码（前端 RSA 加密，失败降级明文）；新密码 6~20 位且不能与原密码相同；**改密成功后后端作废该账号全部会话**，前端主动清理本地登录态并跳回 `/login`。
- 登录成功时后端会记录 `sys_user.last_login_time`，个人中心「最后登录」即为该时间。
- `"参与会话 / 服务评价"` 等无数据来源的占位统计已移除，卡片统计改为「当前角色 / 拥有角色 / 注册天数」。

### 会话记录（客服中心 → 会话记录，`/sessions`）

- 权限：菜单权限码 `sessions:view`（超级管理员 / 管理员 / 客服默认拥有；普通用户与人工客服角色没有该菜单，直接访问 `/sessions` 跳 403）。
- 数据来自真实会话：调用 `GET /ai-serv/api/session-records`（ai-service 汇总 `ai_chat_session` + `human_chat_session`，客户名关联 `sys_user`），不再使用前端 mock 数据（`utils/mock.js` 中的 `sessionList` 已删除）。
- 页面能力（`src/views/sessions/index.vue`）：
  - 筛选：关键字（客户 / 咨询内容 / 客服 / 会话编号）、会话类型（AI 智能客服 / 人工客服）、会话状态（进行中（含排队）/ 已结束）、开始日期范围（`YYYY-MM-DD`，按 Asia/Shanghai 自然日）；「查询」后端分页，每页 10/20/50 条。
  - 列表列：类型、客户（头像首字 + 名称）、人工客服、咨询内容、消息数、状态（AI 已完成/未开始；人工 排队中/进行中/已结束）、开始时间（悬停显示开始与最近更新完整时间）、操作「详情」。
  - 详情弹窗：会话类型 / 状态 / 客户 / 人工客服 / 消息数 / 会话时长 / 开始时间 / 结束（或最近更新）时间 / 会话编号 / 咨询内容 / 结束方，以及完整对话记录（客户、AI 助手、人工客服、系统四种角色气泡，失败回答标注「该条回答生成失败」，最多 1000 条）。
- 工作台（`views/dashboard/index.vue`）：「最近会话」卡片改为读取 `GET /ai-serv/api/session-records?page=1&size=5`（真实数据，`查看全部` 仍跳 `/sessions`）；快捷入口「查看会话记录」与「最近会话」卡片均按 `menuStore.hasPermission('sessions:view')` 控制，无权限角色（如普通用户）不显示、不请求。

### 工作台（概览 → 工作台，`/dashboard`）

- 数据来源：`GET /ai-serv/api/dashboard/overview`（`src/api/dashboard.js#getOverview`，ai-service 聚合真实会话表），`utils/mock.js` 中的演示数据 `dashboardStats` / `weeklyTrend` 已删除，页面不再有 mock 数字。
- 权限：统计卡片、趋势图与「最近会话」均要求当前角色拥有 `sessions:view`（超管 / 管理员 / 客服默认拥有）。无该权限的普通用户不请求概览与会话接口，页面只展示：欢迎横幅、快捷入口（开始 AI 对话 / 个人中心）、引导卡片（AI 智能客服 / 我的会话 / 个人中心）。
- 有权限时展示：
  - 欢迎横幅：按小时问候 + 今日会话摘要（总会话、AI / 人工拆分、最近 7 天累计）。
  - 四张指标卡：今日会话、今日活跃用户、AI 解决率、平均响应；每张含口径说明 tooltip（标题旁问号）、数值、环比文案与语义色（`tone=good` 绿 / `bad` 红 / `flat` 灰；平均响应「下降」为绿色），以及补充说明（AI / 人工拆分、未转人工比例、统计口径）。后端不可用时显示占位 `—`。
  - 最近 7 天会话趋势：原生 Vue + CSS 柱状图，支持「全部 / AI / 人工」切换（纵轴与图例随之重算）、纵轴刻度自适应、每根柱数值标签、悬停明细（星期 + 日期、AI / 人工 / 合计）、今日柱高亮并标注「今天」、底部图例显示 7 天合计条数。
  - 最近会话表格：`GET /ai-serv/api/session-records?page=1&size=5`，列：客户（头像首字）、类型、咨询内容、状态、时间，「查看全部」跳 `/sessions`。
- 快捷入口：开始 AI 对话（所有登录用户）、人工客服台（`human-service:view`）、查看会话记录（`sessions:view`）、个人中心（`profile:view`），按权限逐项显隐。

### 相关文件

- `src/utils/auth.js`：单凭证读写、记住账号、旧槽位清理
- `src/stores/user.js`：`roleId / roleCode / roleName / roles / hasMultipleRoles` getter 与 `switchRole(roleId)` action
- `src/api/auth.js`：`switchRole(roleId)`
- `src/views/login/index.vue`：登录表单 + 角色选择对话框
- `src/layout/index.vue`：顶栏角色徽标与「切换角色」
- `src/views/user-manage/index.vue`：用户多角色分配
- `src/router/index.js`：已登录访问 `/login`、`/register` 重定向 `/dashboard`
- `src/utils/request.js`：401 清凭证跳 `/login?redirect=...`

### 测试账号

- `demo_test_1222 / 123456`：`ROLE_ADMIN`（超管，默认全部权限；另分配有 `ROLE_HUMAN_AGENT`，需切换到「人工客服」角色才能看到并进入人工客服工作台）
- `agent_test / 123456`：`ROLE_HUMAN_AGENT`（单角色，人工客服）——菜单仅有「人工客服工作台」，登录后直接进入 `/human-service` 并自动上线接待；**不能使用 AI 智能客服**（无 `ai-chat:view`，直接访问 `/ai-chat` 显示 403 无权限页，后端对话接口同样 403）；顶栏头像下拉「个人中心」为内置页面，可正常查看 / 修改本人资料与修改密码
- `web_reg_test2 / 123456`：`ROLE_USER + ROLE_HUMAN_AGENT`（多角色示例，登录会弹角色选择）
- 可用超管在「用户管理」给任意账号勾选多个角色后，用该账号重新登录体验选择角色与「切换角色」。
