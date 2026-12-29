# 现有项目资料摘要（企业档案资料客服系统需求规格说明书写作素材）

> 来源：项目源码与 `project-informations/` 下设计文档，均为只读提取；以下每条均注明出处。
> 用途：作为「整体方案」中「已实现功能」与「现状约束」的唯一事实来源；新增业务设计不从此文件编造数字。

## 1. 技术栈与工程结构

- 后端父工程 `ai-service-backend/pom.xml`：Spring Boot `3.5.16`、Spring Cloud `2025.0.3`、Java `17`；模块声明 `user-permissions`、`service-gateway`、`ai-service`（`human-customer-service`、`pay-service` 目录存在但未在父 POM modules 中）。
- 关键依赖（`ai-service-backend/pom.xml`）：MyBatis Spring Boot Starter `3.0.5`、auth0 java-jwt `4.5.0`、Lombok `1.18.46`、Hutool `5.8.32`、spring-boot-starter-data-redis、commons-pool2。
- 认证服务 `user-permissions`（`src/main/resources/application.yaml`）：端口 `8010`，MySQL `localhost:3308/ai_customer_service`，MyBatis `classpath:mapper/*.xml`，`default.depTid: null`、`default.role-id: 3`，`jwt.expiration: 7200000`（2 小时），`jwt.secret: ${JWT_SECRET:dev-only-change-me-please-32chars}`，`rsa.private-key/public-key` 可经环境变量注入。
- 网关 `service-gateway`（`src/main/resources/application.yaml`）：端口 `9080`（WebFlux），当前仅一条路由 `user_permissions`：`Path=/user-serv/**` → `http://localhost:8010`，`StripPrefix=1`；`spring.data.redis` 指向 `localhost:6379`（密码 `123456`），`jwt` 配置与认证服务一致。
- 前端 `ai-service-frontend/package.json`：Vue `^3.5.13`、Vue Router `^4.5.0`、Pinia `^2.3.0`、Element Plus `^2.9.3`、Axios `^1.7.9`、jsencrypt `^3.5.4`、Vite `^6.0.7`。

## 2. 已实现认证与会话能力

- 网关过滤器 `service-gateway/.../filter/AuthGlobalFilter.java`：
  - 白名单：`/user-serv/user_into/login`、`register`、`public-key`；`OPTIONS` 直接放行。
  - 校验链：取 `Authorization` → 不含 `Bearer ` 返回 `401 MISSING_TOKEN`；`JWT.require(Algorithm.HMAC256(secret)).verify()` 验签、`type=access`、`jti` 非空，失败 `401 INVALID_TOKEN`；`reactiveRedis.hasKey("jwt:session:" + jti)`，缺失 `401 SESSION_EXPIRED`，Redis 异常 `503`。
  - 注入下游头：`X-User-Id`（`sub`）、`X-Username`、`X-Jti`、`X-Exp`。
- `user-permissions/.../utils/JwtUtil.java`：HS256 签发，payload 六字段 `sub / username / type=access / jti / iat / exp`；`newJti()` UUID、`computeExpiry()`。
- `user-permissions/.../service/SessionManager.java`：Redis 白名单会话；
  - `jwt:session:{jti}` Hash（`userId/username/jti/exp`，TTL = 剩余有效期），Lua 原子写；
  - `jwt:user-sessions:{userId}` ZSET（member=jti，score=exp，TTL = 会话 TTL + 60 秒）；
  - `createSession` 失败返回 false（fail-closed，不发 token）；`deleteSession(userId, jti)` 删单会话；`revokeAll(userId)` 按 ZSET 批量删并返回删除数。
- `user-permissions/.../service/impl/UserInfoServiceImpl.java`：
  - `Login` 支持 `encrypted` RSA 密文解密、BCrypt 校验、`status=0 && is_deleted=0` 检查、签发 token、写 Redis 会话、写后复核账号状态并发兜底；
  - `Register` 校验用户名/密码长度 6~20、唯一性、BCrypt 加密、默认绑定 `default.role-id=3`；
  - `logout(userId, jti)` 删除单个会话；
  - `changePassword(userId, oldPassword, newPassword, encrypted)` 校验原密码、长度、不得与原密码相同，改密后 `revokeAll(userId)`。
- `user-permissions/.../service/PasswordCryptoService.java`：支持 `rsa.private-key`/`rsa.public-key`（PEM 或 Base64），未配置时启动生成 2048 位临时密钥对；`resolvePassword(value, encrypted)` 解密失败抛 `IllegalArgumentException`。
- `user-permissions/.../controller/UserInfo.java`：`/user_into/public-key`、`/login`、`/register`、`/logout`、`/change-password`。
- `user-permissions/.../exception/GlobalExceptionHandler.java`：`IllegalStateException` → HTTP 503。
- 前端 `src/utils/auth.js`（token 存 `localStorage`）、`src/utils/rsa.js`（`jsencrypt` 加密，失败降级明文并告警）、`src/utils/request.js`（请求头 `Authorization: Bearer <token>`，401 清本地态并依据 `X-Auth-Reason` 提示，当前只映射 `SESSION_EXPIRED`）、`src/stores/user.js`（`setSession`/`clearSession`/`login`/`register`/`logout`）、`src/api/auth.js`（登录/注册/退出/hello）。

## 3. 已实现 RBAC 与动态菜单

- 数据库五表（`project-informations/database-table-design/init.sql`）：`sys_user`、`sys_role`、`sys_permission`、`sys_user_role`、`sys_role_permission`。
  - `sys_role` 含 `data_scope`（1=全部数据，4=仅本人数据）；
  - `sys_permission` 含 `parent_id / perm_code / perm_name / type(M菜单,B按钮,A接口) / path / component / icon / sort_order / visible / status`；
  - `sys_user` 含 `username(唯一) / email(唯一) / phone(唯一) / password_hash / nickname / status / dept_id / is_deleted / created_at / updated_at`。
- 三类角色矩阵（`project-informations/database-table-design/rbac-roles-upgrade.sql`）：`ROLE_ADMIN` 超级管理员（12 项权限，data_scope=1）、`ROLE_MANAGER` 管理员（9 项导航只读，无 `user:add/edit/delete`，data_scope=1）、`ROLE_USER` 普通用户（4 项导航，data_scope=4）。
- `user-permissions/.../service/impl/AuthzServiceImpl.java`：`getPermissions(userId)` 通过 `SysPermissionMapper.selectByUserId` 五表联查、`getRoles(userId)`、`getDataScope(userId)`、`requirePermission(userId, permCode)`。
- `user-permissions/.../service/impl/MenuServiceImpl.java`：按权限列表构建两级菜单树，返回 `menus / permissions / roles`；`SysPermissionMapper.selectVisibleGroups()` 补齐父分组。
- `user-permissions/.../controller/SystemFront.java`：`GET /system_front/menus` 用网关注入 `X-User-Id`；`GET /system_front/dashboard` 当前 `return null`（空实现）。
- `user-permissions/.../controller/UserManageController.java`：`GET /system_front/users`、`POST /users`（支持 `encrypted`、默认绑定 `ROLE_USER`、`roleId` 校验）、`PUT /users/{id}`（`status∈{0,1}`、禁停自己、0→非0 时 `revokeAll`）、`DELETE /users/{id}`（逻辑删除 + `revokeAll`）、`POST /users/{id}/kickout`（需 `user:edit`，返回剔除会话数）。
- 前端 `src/router/dynamicRoutes.js`：`COMPONENT_MAP` 白名单映射组件，不直接动态 import 数据库返回字符串；`buildDynamicRoutes(menus)` 注册动态路由。`src/directives/permission.js` 按钮级权限指令。
- 前端 `src/layout/index.vue`：动态菜单渲染、`authApi.hello()` 连通性检测、退出登录。
- 前端现有页面（`src/views/`）：`dashboard`、`ai-chat`、`human-service`、`sessions`、`user-manage`、`profile`、`register`、`login`、`error/404`。其中 `ai-chat`、`human-service`、`sessions`、`dashboard` 仍使用 `src/utils/mock.js` 的模拟数据；`profile` 页修改资料/密码未开放（后端已提供 `change-password` 但前端未接入）。

## 4. 已知问题清单（承接 `project-informations/problem/day1.md`）

- 已修复：#1 停用/删除/改密后旧 token 有效（Redis 白名单会话）；#8 网关将下游异常吞成 401（Redis 异常单独 503）。
- P0 未闭环：#2 `user-permissions` 直连 8010 可伪造 `X-User-Id`；#3 缺角色分配与角色/权限管理闭环；#4 账号自保（至少保留一个可用超管、禁止操作其他超管）；#5 密码复杂度、默认密码、登录限流、改资料。
- P1 未闭环：#6 用户列表时间显示少一天（时区/Jackson UTC 序列化）；#7 单点互斥与 refresh 未实现；#9 遗留 `ROLE_CUSTOMER_SERVICE` 与孤立 `sys_user_role`；#10 `/system_front/dashboard` 空实现；#11 角色变更后前端菜单缓存不刷新。
- P2 未闭环：#12 `selectMinDataScopeByUserId` 注释与 MIN 语义相反；#13 逻辑删除与唯一索引冲突；#14 前端搜索按钮无意义、列表无分页、多角色标签样式；#15 JWT secret 明文默认值、localStorage XSS 风险、无 CSP、无操作审计日志。

## 5. 博客/设计文档口径

- `project-informations/JWT深入理解.md`：通用 JWT 博客版（三段结构、HS256 签名计算、验签是比对、白名单会话、安全边界），不含项目内容。
- `project-informations/dynamic-menu-design.md`：动态菜单与前端动态路由设计方案（早期版本，部分描述与现状有出入，如“黑名单”应为“白名单会话”）。
- `project-informations/login-token-design.md` / `login-token-design-2.md`：早期会话/令牌设计稿；其中版本号方案未落地，实际落地为 Redis 白名单会话。
