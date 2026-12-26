# 用户权限管理问题清单（Day 1）

- 排查日期：2026-12-25
- 排查范围：网关鉴权、RBAC 五表、菜单接口、用户管理、前端路由/按钮权限、会话注销
- 结论：主链路可用，但仍存在安全边界、功能闭环、数据遗留三类问题

## P0：安全边界问题

- [x] **1. 停用/删除用户后，旧 token 在有效期内仍可用**（2026-12-26 已修复：Redis 白名单会话）
  - 实测：超管将 `15023427877` 置 `status=1` 后，其原 token 调 `GET /menus`、`GET /users` 仍返回 200；重新登录才返回 403「账号已禁用」（测试后已恢复 status=0）
  - 原因：网关只查 `jwt:blacklist:{jti}`，不查用户状态/会话版本；`login-token-design-2.md` 中的 `jwt:ver:{userId}` / `jwt:session` 尚未落地
  - 影响：被禁用/删除账号仍可操作最多 2 小时（JWT 有效期）；改密后也无法踢旧 token
  - 建议：网关增加用户会话版本/状态校验（Redis `jwt:ver:{userId}` 或会话表），停用、删除、改密时递增版本
  - ✅ 已落地：登录写 `jwt:session:{jti}`（Hash）+ `jwt:user-sessions:{userId}`（ZSET 索引）；网关只认会话，缺失即 401 `X-Auth-Reason: SESSION_EXPIRED`；退出删单会话，停用/删除/改密/强制下线清空该用户全部会话；重新启用后旧 token 仍 401（`GET jwt:session:*`、`ZCARD jwt:user-sessions:{id}` 实测通过）

- [ ] **2. user-permissions 无自身鉴权，直连 8010 可伪造 `X-User-Id`**
  - 实测：`curl -H "X-User-Id: <超管id>" http://localhost:8010/system_front/users` 返回 200，包含全部用户的手机号/邮箱
  - 原因：`SecurityConfig` 只有 BCrypt Bean，无认证过滤链；8010 监听 `*:8010`
  - 影响：任何能访问 8010 的人可绕过网关冒充超管
  - 建议：8010 仅对网关开放（内网/防火墙/绑定 127.0.0.1），或下游校验网关签名/共享密钥

- [ ] **3. 缺少角色分配与角色/权限管理闭环**
  - 现象：前端新增弹窗无角色选择、编辑弹窗不改角色；后端 `update()` 不处理角色；无角色/权限管理接口与页面
  - 影响：超管只能手工改数据库 `sys_user_role` 才能调整角色；`create()` 虽支持 `roleId` 但前端不传，实际只能建普通用户
  - 建议：补角色列表接口、用户角色分配、角色权限配置页面/接口

- [ ] **4. 账号自保与业务边界缺失**
  - `delete()` 只禁止删除自己；`update()` 无任何保护：可停用自己、可停用/删除其他超管
  - `status` 无枚举校验（可写 2、9 等任意值）
  - 无「至少保留一个可用超管」约束
  - 建议：禁止停用当前登录账号；校验 status ∈ {0,1}；禁止停用/删除最后一个可用超管
  - 部分修复（2026-12-26）：已校验 `status ∈ {0,1}`、禁止停用当前登录账号、删除改为逻辑删除；仍缺「至少保留一个可用超管 / 禁止操作其他超管」

- [ ] **5. 改密/改资料缺失；默认密码与密码策略薄弱**
  - `profile` 页「修改资料/修改密码」仅提示“待后端接口支持后开放”
  - 注册仅校验密码长度 6-20 位，无复杂度要求；管理端新增默认密码固定 `123456`
  - `create()` 直接传 `password: ""` 会 `encode("")` 建出空密码账号（前端不传，但 API 可被利用）
  - 无登录失败限流/锁定/验证码，注册接口无限流
  - 建议：补改密/改资料接口；密码非空校验与复杂度；首次登录强制改密；登录限流
  - 部分修复（2026-12-26）：新增 `POST /user_into/change-password`（校验原密码、长度 6~20、不得与原密码相同，改密后作废全部会话）；改资料接口、复杂度/限流、默认密码仍未处理

## P1：功能与数据问题

- [ ] **6. 用户列表时间显示少一天（时区）**
  - 实测：DB `created_at=2026-12-25 07:45` → 接口返回 `2026-12-24T23:45:22.000+00:00`，前端 `slice(0,10)` 显示 `2026-12-24`
  - 原因：Jackson 未配置时区（接口按 UTC 序列化，DB 为东八区本地时间）
  - 建议：配置 `spring.jackson.time-zone: Asia/Shanghai`（或统一 date-format），前端按本地时间格式化

- [ ] **7. 会话管控 v2 未落地**
  - `login-token-design-2.md` 的单点登录、强制下线、改密即失效、refresh 均未实现
  - 网关白名单中的 `/user-serv/user_into/refresh` 实测返回 404（无对应接口）
  - JWT 有效期 2 小时，过期直接要求重新登录
  - 建议：按 design-2 落地会话表/版本号、refresh 接口
  - 部分修复（2026-12-26）：强制下线（`POST /system_front/users/{id}/kickout`）、改密即失效、停用/删除即失效已落地（白名单会话方案，未用版本号）；单点互斥（同账号挤下线）、refresh 仍未实现

- [x] **8. 网关将所有下游异常吞成 401**（2026-12-26 已修复）
  - `AuthGlobalFilter` 的 `onErrorResume(e -> unauthorized(exchange))` 包住了整条链路
  - 影响：user-permissions 宕机或下游抛错时返回 401，前端清 token 跳登录，误导为“登录过期”，难以排障
  - 建议：仅认证失败返回 401；下游连接失败/异常返回 502/503，并只对 Redis 查询做容错
  - ✅ 已落地：仅 Redis 会话查询异常映射为 503 `{"code":503,"msg":"认证服务暂不可用，请稍后重试"}`，不再把下游异常伪装成 401；实测（网关指向错误 Redis 端口）返回 503

- [ ] **9. 遗留数据未清理**
  - `sys_role` 仍保留旧角色 `ROLE_CUSTOMER_SERVICE`（id=2，7 个权限，无用户绑定）
  - `sys_user_role` 有 1 条孤立记录：`user_id=2136090566705008640`（用户已被物理删除）
  - 影响：若误绑旧角色会获得未定义权限；统计/角色列表混入旧角色
  - 建议：清理旧角色及其 `sys_role_permission`，删除孤立 `sys_user_role` 记录

- [ ] **10. `/system_front/dashboard` 是空实现**
  - `SystemFront.dashboard()` 直接 `return null`，实测 HTTP 200、0 字节
  - 前端 dashboard 页仍使用 mock 数据
  - 建议：补真实聚合接口（按角色/数据范围返回），或移除该空接口

- [ ] **11. 角色/权限变更后前端不自动刷新**
  - 后端权限实时查库（立即生效），但前端 `menuStore.loaded=true` 后不再拉 `/menus`
  - 影响：调整角色后旧页面菜单/按钮仍是旧缓存，需刷新或重新登录
  - 建议：菜单接口返回权限版本号，或路由守卫在版本变化时重新拉取

## P2：细节与可维护性

- [ ] **12. 注释与语义不一致**
  - `SysRoleMapper.selectMinDataScopeByUserId` 注释写“最严格”，但 `MIN` 实际取到最宽（1=全部 < 4=仅本人）
  - 多角色权限取并集本身合理，需确认业务预期并修正注释

- [ ] **13. 逻辑删除与唯一索引冲突**
  - 删除用户后 username/email/phone 仍占用唯一索引，同名/同邮箱无法再注册
  - 建议：唯一索引调整为含 `is_deleted` 或删除标识列

- [ ] **14. 代码细节**
  - `UserInfoServiceImpl.Login()` 每次 `new BCryptPasswordEncoder()`，未复用注入的 Bean
  - 前端用户管理搜索按钮 `@click="keyword = keyword"` 无意义（输入已实时过滤）
  - 用户列表无分页；多角色时 `roleName === '超级管理员'` 的标签样式判断不命中（仅样式影响）

- [ ] **15. 配置与基础设施加固**
  - JWT `secret` 存在明文默认值 `dev-only-change-me-please-32chars`，生产必须用 `JWT_SECRET`
  - token 存 localStorage（XSS 风险），无 CSP
  - 无操作审计日志（谁改/删了谁无法追溯）

## 已确认正常（无需处理）

- [x] 无 token 访问受保护接口 → 401
- [x] 退出登录删除 Redis 会话 `jwt:session:{jti}`，旧 token 立即 → 401（2026-12-26 由黑名单切换为白名单会话）
- [x] 管理员（ROLE_MANAGER）写接口 `POST /users` → 403，且 msg 正确返回前端
- [x] 三类角色权限矩阵与数据库一致：ROLE_ADMIN 12 项、ROLE_MANAGER 9 项（只读）、ROLE_USER 4 项
- [x] 当前无未分配角色的在用用户；注册/新增自动绑 `ROLE_USER`
- [x] 用户列表按 `data_scope` 隔离，不返回 `password_hash`；Long ID 已字符串化避免 JS 精度丢失
