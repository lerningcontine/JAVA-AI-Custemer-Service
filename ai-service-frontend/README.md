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
- `ROLE_ADMIN`（超级管理员）默认拥有全部权限（所有启用菜单与权限码），且可切换到任意启用角色；普通账号只能切换到已分配给自己的角色。
- 未分配任何角色的账号无法登录（403「账号未分配角色，请联系管理员」）。

### 登录 / 切换流程

1. `POST /user_into/login` 成功后返回 `{ accessToken, userId, username, nickname, roleId, roleCode, roleName, roles: [{ roleId, roleCode, roleName, description, dataScope }] }`。
2. 若 `roles.length > 1`，登录页弹出「选择进入系统的角色」对话框（不可点遮罩/关闭按钮关闭，需明确选择或退出登录）：
   - 每个角色卡片可直接以该角色进入；默认角色（列表第一个，按 `sort_order`）可直接进入。
   - 选择非默认角色时调用 `POST /user_into/switch-role?roleId=` 换取新 token（新会话建立后吊销旧会话），再进入系统。
3. 进入后按所选角色动态注册菜单与路由；无 `dashboard:view` 权限的角色自动落到第一个有权限的菜单。
4. 顶栏显示当前角色徽标（`el-tag`）；头像菜单 →「切换角色」（仅多角色账号可见）→ 选择后整页刷新 `/dashboard`，重新拉取新角色菜单。
5. 退出登录会调用 `authApi.logout()` 吊销服务端会话并清空 Pinia / 动态路由，避免复用旧角色菜单。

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

- `demo_test_1222 / 123456`：`ROLE_ADMIN`（超管，默认全部权限）
- `agent_test / 123456`：`ROLE_HUMAN_AGENT`（单角色，人工客服）——菜单仅有「人工客服工作台」，登录后直接进入 `/human-service` 并自动上线接待；**不能使用 AI 智能客服**（无 `ai-chat:view`，直接访问 `/ai-chat` 显示 403 无权限页，后端对话接口同样 403）
- `web_reg_test2 / 123456`：`ROLE_USER + ROLE_HUMAN_AGENT`（多角色示例，登录会弹角色选择）
- 可用超管在「用户管理」给任意账号勾选多个角色后，用该账号重新登录体验选择角色与「切换角色」。
