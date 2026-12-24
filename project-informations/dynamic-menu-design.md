# AI 客户平台 — 基于 RBAC 的动态菜单与前端动态路由方案

> 版本：v1.0
> 适用范围：`ai-service-backend/user-permissions` + `ai-service-frontend`
> 状态：设计方案，待确认后再实施
> 前置依赖：已实现的「JWT 签发 + 网关 `AuthGlobalFilter` 验签 + `X-User-Id` 透传 + 前端路由守卫」

---

## 目录

1. [目标与现状盘点](#1-目标与现状盘点)
2. [总体架构与职责分工](#2-总体架构与职责分工)
3. [数据模型与初始化数据](#3-数据模型与初始化数据)
4. [后端方案](#4-后端方案)
5. [前端方案](#5-前端方案)
6. [完整时序与刷新重建](#6-完整时序与刷新重建)
7. [安全边界与常见坑](#7-安全边界与常见坑)
8. [实施步骤与验证清单](#8-实施步骤与验证清单)
9. [文件清单](#9-文件清单)

---

## 1. 目标与现状盘点

### 1.1 目标

按登录用户的角色动态生成侧边栏导航与可访问路由：不同角色登录后看到不同菜单，未授权的页面连前端路由都不存在，且刷新页面后重建、退出登录时清空。

### 1.2 现状实测

| 项 | 现状 | 结论 |
|---|---|---|
| RBAC 五表 | `sys_user` 3 条；`sys_role` / `sys_permission` / `sys_user_role` / `sys_role_permission` **均为 0 条** | ⚠️ 必须先灌入角色与权限种子数据，否则菜单为空 |
| `sys_permission` 字段 | `parent_id / perm_code / perm_name / type(M菜单,B按钮,A接口) / path / component / icon / sort_order / visible / status` | ✅ 足以描述两级菜单树与权限码 |
| MBG 产物 | 五表实体与 Mapper 已生成，`@MapperScan` 已配置 | ✅ 自定义 SQL 建议放 Mapper 注解 + `@ResultMap`，避免 MBG 重跑覆盖 |
| 后端控制器 | `SystemFront.java`：`@RequestMapping("/system_front")` + `@GetMapping("/dashboard")`（当前 `return null`） | ✅ 菜单接口挂在同一控制器下，路径 `/system_front/menus` |
| 前端路由 | `router/index.js` 写死 `asyncRoutes`（6 个业务页面），已有 `beforeEach` 守卫 | 需改造为动态注册 |
| 侧边栏 | `layout/index.vue` 从 `asyncRoutes` 的 `children` 按 `meta.group` 分组渲染 | 需改为从菜单 store 渲染 |

> 注意：后端类路径此前曾为 `/system_fronnt`（多一个 n），现已修正为 `/system_front`；前端 `src/api/dashboard.js` 需同步。

---

## 2. 总体架构与职责分工

| 端 | 职责 | 说明 |
|---|---|---|
| **后端** | 权限判定 + 菜单树数据源 | 按网关注入的 `X-User-Id` 联查 RBAC 五表，返回「菜单树 + 权限码 + 角色编码」，绝不信任前端传来的角色 |
| **前端** | 动态路由注册 + 侧边栏渲染 + 按钮级展示 | 将后端菜单树映射为本地组件（白名单），`router.addRoute()` 注册，Pinia 存菜单供侧边栏消费 |

```mermaid
sequenceDiagram
    participant C as 前端
    participant G as service-gateway (9080)
    participant U as user-permissions (8010)
    participant M as MySQL (3308)

    C->>G: GET /api/system_front/menus (Authorization: Bearer <token>)
    G->>G: 验签 + 黑名单 + 注入 X-User-Id
    G->>U: /system_front/menus
    U->>M: 五表联查该用户权限
    M-->>U: sys_permission 列表 + 角色编码
    U->>U: 拼装两级菜单树 + permCodes + roles
    U-->>C: {code:200, data:{menus, permissions, roles}}
    C->>C: 组件白名单映射 → router.addRoute() → 渲染侧边栏
```

---

## 3. 数据模型与初始化数据

### 3.1 菜单树约定

利用 `sys_permission.parent_id` 表达两级结构，与现有侧边栏的「分组标题 + 菜单项」一致：

| 层级 | parent_id | type | path | component | 作用 |
|---|---|---|---|---|---|
| 一级 | `0` | `M` | `NULL` | `NULL` | 侧边栏分组名（概览 / 客服中心 / 系统管理），`perm_name` 即分组标题 |
| 二级 | 分组 id | `M` | 如 `/dashboard` | 如 `dashboard/index` | 具体页面菜单，`perm_name` 即菜单标题，`icon` 即 Element Plus 图标名 |
| 权限项 | 任意 | `B` / `A` | `NULL` | `NULL` | 只收集 `perm_code` 供按钮/接口级鉴权，不生成菜单 |

查询过滤条件：`p.status = 0`、`r.status = 0`、`p.visible != 0`（仅菜单节点）。

### 3.2 初始化数据（种子 SQL）

单独提供 `project-informations/database-table-design/rbac-menu-init.sql`（`INSERT IGNORE`，可重复执行），包含：

- **3 个角色**：`ROLE_ADMIN`（超级管理员）、`ROLE_CUSTOMER_SERVICE`（客服）、`ROLE_USER`（普通用户）；
- **3 个分组 + 6 个页面菜单**：覆盖现有 6 个前端页面（`/dashboard`、`/ai-chat`、`/human-service`、`/sessions`、`/user-manage`、`/profile`），`component` 与 `icon` 与 `asyncRoutes` 现有值一一对应；
- **3 个按钮权限**：`user:add`、`user:edit`、`user:delete`；
- **角色-权限关联**：ADMIN 全量；客服 = 概览 + 客服中心 + 个人中心；普通用户 = 工作台 + AI 对话 + 个人中心；
- **用户-角色关联**：把库中现有 3 个测试用户分别绑定 ADMIN / USER / CUSTOMER_SERVICE，便于直接用不同账号验证。

> 导入命令（由你执行）：
> ```bash
> docker exec -i AI-Customer-Service-Java mysql -uroot -proot ai_customer_service \
>   < project-informations/database-table-design/rbac-menu-init.sql
> ```

---

## 4. 后端方案

### 4.1 响应 DTO

**`entity/MenuVO.java`**（菜单树节点）：`id / parentId / path / component / title / icon / permCode / sortOrder / children`。

**`entity/UserMenuVO.java`**（接口响应体）：
```java
private List<MenuVO> menus = new ArrayList<>();       // 菜单树
private List<String> permissions = new ArrayList<>(); // 全部 permCode（含 M/B/A）
private List<String> roles = new ArrayList<>();       // 角色编码列表
```

### 4.2 Mapper 扩展（注解 SQL + 复用 XML 的 BaseResultMap）

不改动 MBG 生成的 XML，避免重新生成时丢失自定义 SQL：

```java
// SysPermissionMapper.java
@Select("SELECT DISTINCT p.id, p.parent_id, p.perm_code, p.perm_name, p.type, "
        + "p.path, p.component, p.icon, p.sort_order, p.visible, p.status, "
        + "p.created_at, p.updated_at "
        + "FROM sys_permission p "
        + "JOIN sys_role_permission rp ON rp.perm_id = p.id "
        + "JOIN sys_user_role ur ON ur.role_id = rp.role_id "
        + "JOIN sys_role r ON r.id = ur.role_id "
        + "WHERE ur.user_id = #{userId} AND p.status = 0 AND r.status = 0 "
        + "ORDER BY p.sort_order ASC, p.id ASC")
@ResultMap("com.rootbridge.zhixiang.userpermissions.mapper.SysPermissionMapper.BaseResultMap")
List<SysPermission> selectByUserId(@Param("userId") Long userId);

// SysRoleMapper.java
@Select("SELECT DISTINCT r.role_code FROM sys_role r "
        + "JOIN sys_user_role ur ON ur.role_id = r.id "
        + "WHERE ur.user_id = #{userId} AND r.status = 0")
List<String> selectRoleCodesByUserId(@Param("userId") Long userId);
```

### 4.3 Service 逻辑（`MenuService` / `MenuServiceImpl`）

1. 调 `selectByUserId(userId)` 取权限列表、`selectRoleCodesByUserId(userId)` 取角色编码；
2. 遍历权限：所有非空 `permCode` 收集进 `permissions`（含按钮/接口权限）；
3. 仅 `type = "M"` 且 `visible != 0` 的项参与菜单树构建：`parentId == 0 || null` 为分组，其余按 `parentId` 挂到分组的 `children`；找不到父分组的孤儿节点直接挂根（容错）；
4. 返回 `new UserMenuVO(menus, permCodes, roles)`。

> 可选增强：加 Redis 缓存 `jwt:menus:{userId}`（TTL 30 分钟），角色/权限变更时删除该 key 使其重建；一期可先直查库，登录与刷新各查一次，压力很小。

### 4.4 Controller（`SystemFront.java`）

```java
@GetMapping("/menus")
public ReturnInformation menus(@RequestHeader("X-User-Id") Long userId) {
    return ReturnInformation.of(200, menuService.getUserMenus(userId), "ok");
}
```

**绝不能加入网关 `WHITE_LIST`**：依赖网关验签后注入的 `X-User-Id`，否则任何人都可传任意 userId 拿到别人的菜单。

---

## 5. 前端方案

### 5.1 API 与 Store

- `src/api/menu.js`：`menuApi.getMenus()` → `GET /api/system_front/menus`（经 Vite rewrite → 网关 `/user-serv/system_front/menus`）。
- `src/stores/menu.js`（Pinia）：
  - state：`menus = []`、`permissions = []`、`roles = []`、`loaded = false`；
  - actions：`loadMenus()`（调用接口并赋值，`loaded = true`）、`clearMenus()`（重置全部）、`hasPermission(code)`（判断 `permissions.includes(code)`）。

### 5.2 组件白名单映射（`src/router/dynamicRoutes.js`）

**不要用数据库返回的 component 字符串直接动态 import**，维护一张显式白名单：

```js
export const COMPONENT_MAP = {
  'dashboard/index': () => import('@/views/dashboard/index.vue'),
  'ai-chat/index': () => import('@/views/ai-chat/index.vue'),
  'human-service/index': () => import('@/views/human-service/index.vue'),
  'sessions/index': () => import('@/views/sessions/index.vue'),
  'user-manage/index': () => import('@/views/user-manage/index.vue'),
  'profile/index': () => import('@/views/profile/index.vue')
}
```

`buildDynamicRoutes(menus)` 将菜单树中每个有 `path` 的节点转成路由对象：

```js
{
  path: item.path,
  name: 'Dynamic_' + item.permCode,
  component: COMPONENT_MAP[item.component],  // 白名单未命中则跳过
  meta: { title: item.title, icon: item.icon, permCode: item.permCode,
          group: group.title, dynamic: true }
}
```

再用 `router.addRoute('Layout', route)` 挂到布局路由下（给现有 `/` 布局路由加 `name: 'Layout'`）。

### 5.3 路由守卫：刷新重建与防循环

`router.beforeEach` 升级为异步守卫：

```js
router.beforeEach(async (to) => {
  if (to.meta.public) return true
  if (!isTokenValid()) {
    clearAuth()
    window.dispatchEvent(new CustomEvent('auth:cleared'))
    return { path: '/login', query: { redirect: to.fullPath } }
  }

  const menuStore = useMenuStore()
  if (!menuStore.loaded) {
    try {
      await menuStore.loadMenus()
      registerDynamicRoutes(menuStore.menus)
    } catch (e) {
      // 菜单接口失败时：用静态兜底路由或清空，避免白屏
      menuStore.loaded = true
    }
    return { ...to, replace: true }   // 重新触发导航，让新注册路由生效
  }
  return true
})
```

要点：
- 刷新页面（F5）后 `addRoute` 的内存路由清空、`menuStore.loaded` 重置为 `false`，守卫会自动重新拉菜单并注册；
- `return { ...to, replace: true }` 触发一次重新导航，此时 `loaded = true` 直接放行，**不会死循环**；
- 若目标路径不在动态路由表中，命中 `/:pathMatch(.*)*` → 跳 `/404`。

### 5.4 侧边栏改造（`layout/index.vue`）

`menuGroups` 从写死的 `asyncRoutes` 改为从 `menuStore.menus` 计算：

```js
const menuGroups = computed(() => menuStore.menus.map(group => ({
  name: group.title,
  items: (group.children || []).map(item => ({
    path: item.path,
    meta: { title: item.title, icon: item.icon }
  }))
})))
```

模板无需改动（`el-menu-item` 的 `item.meta.icon / item.meta.title` 保持一致）。

### 5.5 退出清理与按钮级权限

- 在 `main.js` 的 `auth:cleared` 监听里，除 `useUserStore(pinia).clearSession()` 外，再调用 `useMenuStore(pinia).clearMenus()` 并逐个 `router.removeRoute(route.name)` 移除所有 `meta.dynamic` 的路由，防止换账号后残留上一个用户的路由；
- 可选：`src/directives/permission.js` 注册 `v-permission="'user:delete'"`，内部调 `menuStore.hasPermission(value)` 控制按钮显隐，后端接口再按 `perm_code` 兜底校验。

---

## 6. 完整时序与刷新重建

```
首次登录 / 直接访问 /user-manage
  → beforeEach：token 有效？否 → /login?redirect=/user-manage
  → 是，但 menuStore.loaded = false
  → GET /api/system_front/menus（带 Authorization）
  → 网关验签 + X-User-Id → 后端五表联查 → 返回菜单树 + permCodes + roles
  → 前端白名单映射 + router.addRoute() → loaded = true
  → return { ...to, replace: true } 重新导航 → 渲染 layout + 目标页面
  → 页面 onMounted 请求表格数据（再次独立经过网关 + RBAC 授权）

F5 刷新：内存路由与 Pinia 清空 → 重复上述过程
切换账号 / 退出：auth:cleared → 清 token / menuStore / 动态路由 → 重新登录加载新菜单
```

---

## 7. 安全边界与常见坑

| 风险 | 应对 |
|---|---|
| 伪造 `X-User-Id` 拿别人菜单 | 菜单接口不放白名单，只信任网关注入的头；下游 8010 端口生产需隔离 |
| 数据库 `component` 被篡改加载任意组件 | 前端用 `COMPONENT_MAP` 白名单映射，未命中直接跳过 |
| 菜单可见 ≠ 接口可访问 | 每个业务接口仍须网关认证 + 下游按 `perm_code` 做 RBAC 授权；`v-permission` 只是体验 |
| 刷新后死循环 | `menuStore.loaded` 标志位 + 失败时也置 true；`replace: true` 只重进一次 |
| 换账号残留旧路由 | `auth:cleared` 时移除所有 `meta.dynamic` 路由并清 menuStore |
| 新注册用户无角色 → 菜单为空 | 注册时分配默认角色 `ROLE_USER`，或前端在菜单为空时用兜底页面 |
| 角色/权限改了前端不更新 | 重新登录或刷新时重建；若需立即生效， Redis 缓存 key 一并删除 |

---

## 8. 实施步骤与验证清单

1. **导入种子 SQL**（`/menus` 接口上线前必须有数据）；
2. **后端**：新增 DTO、Mapper 注解方法、Service、Controller，编译并重启 8010；
3. **前端**：新增 api/menu.js、stores/menu.js、router/dynamicRoutes.js，改造 router/index.js、layout/index.vue、main.js，构建；
4. **验证**：
   - 用 ADMIN 账号登录 → 侧边栏 3 个分组 6 个菜单全部可见；
   - 用 `ROLE_USER` 账号登录 → 只见「概览/工作台、AI 智能客服、个人中心」，手输 `/user-manage` 跳 404；
   - F5 刷新 → 菜单与路由正常重建，不闪屏、不循环；
   - 退出登录换账号 → 菜单随新角色变化；
   - `curl -H "Authorization: Bearer <token>" http://localhost:9080/user-serv/system_front/menus` 返回 `code:200`；不带 token 返回 401。

---

## 9. 文件清单

| 端 | 文件 | 动作 |
|---|---|---|
| 数据库 | `project-informations/database-table-design/rbac-menu-init.sql` | 新增（种子数据） |
| 后端 | `entity/MenuVO.java`、`entity/UserMenuVO.java` | 新增 |
| 后端 | `mapper/SysPermissionMapper.java`、`mapper/SysRoleMapper.java` | 追加注解查询方法 |
| 后端 | `service/MenuService.java`、`service/impl/MenuServiceImpl.java` | 新增 |
| 后端 | `controller/SystemFront.java` | 追加 `/menus` 接口 |
| 前端 | `api/dashboard.js` | 路径同步为 `/system_front/dashboard` |
| 前端 | `api/menu.js`、`stores/menu.js`、`router/dynamicRoutes.js` | 新增 |
| 前端 | `router/index.js`、`layout/index.vue`、`main.js` | 改造 |
| 前端（可选） | `directives/permission.js` | 按钮级权限指令 |
| 文档 | `project-informations/dynamic-menu-design.md` | 本方案 |
