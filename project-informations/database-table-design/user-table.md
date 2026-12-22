# 用户与权限表设计

> 项目：员工 AI 客服平台（AI-Customer-Service-Java）
> 模块：User-Permissions（认证授权服务）
> 模型：RBAC（Role-Based Access Control，基于角色的访问控制）
> 数据库：MySQL 8.0 / 字符集 utf8mb4

---

## 一、设计概述

用户与权限采用经典的 **RBAC 模型**。核心不是单张用户表，而是 **三张实体表 + 两张关联表**：

- 实体表：`sys_user`（用户）、`sys_role`（角色）、`sys_permission`（权限）
- 关联表：`sys_user_role`（用户-角色）、`sys_role_permission`（角色-权限）

用户不直接绑定权限，而是通过"用户 → 角色 → 权限"间接获得权限，便于批量授权和权限回收。

### 表关系图

```
sys_user ──< sys_user_role >── sys_role ──< sys_role_permission >── sys_permission
                                                                        │
                                                                    (parent_id 自关联，权限树)
```

- 一个用户可拥有多个角色，一个角色可分配给多个用户（多对多）
- 一个角色可拥有多个权限，一个权限可授予多个角色（多对多）
- `sys_permission.parent_id` 自关联形成树形结构（菜单 / 按钮 / 接口）

---

## 二、表清单

| 序号 | 表名 | 说明 |
|---|---|---|
| 1 | `sys_user` | 用户表 |
| 2 | `sys_role` | 角色表 |
| 3 | `sys_permission` | 权限表 |
| 4 | `sys_user_role` | 用户-角色关联表 |
| 5 | `sys_role_permission` | 角色-权限关联表 |

---

## 三、表结构详解

### 3.1 sys_user 用户表

| 字段 | 类型 | 允许空 | 说明 |
|---|---|---|---|
| `id` | BIGINT | 否 | 主键，雪花 ID |
| `username` | VARCHAR(64) | 否 | 登录账号，唯一索引 |
| `password_hash` | VARCHAR(128) | 否 | 密码哈希（BCrypt / Argon2），禁止明文 |
| `nickname` | VARCHAR(64) | 是 | 昵称 |
| `real_name` | VARCHAR(64) | 是 | 实名 |
| `email` | VARCHAR(128) | 是 | 邮箱，唯一索引 |
| `phone` | VARCHAR(20) | 是 | 手机号，唯一索引 |
| `avatar` | VARCHAR(255) | 是 | 头像 URL（媒体文件服务） |
| `dept_id` | BIGINT | 是 | 所属部门 ID（数据权限用） |
| `status` | TINYINT | 否 | 状态：0 正常 / 1 禁用 / 2 锁定 |
| `is_deleted` | TINYINT | 否 | 逻辑删除：0 否 / 1 是 |
| `last_login_time` | DATETIME | 是 | 最后登录时间 |
| `last_login_ip` | VARCHAR(64) | 是 | 最后登录 IP |
| `created_at` | DATETIME | 否 | 创建时间 |
| `updated_at` | DATETIME | 否 | 更新时间 |

**DDL：**

```sql
CREATE TABLE sys_user (
    id              BIGINT       NOT NULL COMMENT '主键ID',
    username        VARCHAR(64)  NOT NULL COMMENT '登录账号',
    password_hash   VARCHAR(128) NOT NULL COMMENT '密码哈希（BCrypt/Argon2）',
    nickname        VARCHAR(64)  DEFAULT NULL COMMENT '昵称',
    real_name       VARCHAR(64)  DEFAULT NULL COMMENT '实名',
    email           VARCHAR(128) DEFAULT NULL COMMENT '邮箱',
    phone           VARCHAR(20)  DEFAULT NULL COMMENT '手机号',
    avatar          VARCHAR(255) DEFAULT NULL COMMENT '头像URL',
    dept_id         BIGINT       DEFAULT NULL COMMENT '所属部门ID',
    status          TINYINT      NOT NULL DEFAULT 0 COMMENT '状态 0正常 1禁用 2锁定',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除 0否 1是',
    last_login_time DATETIME     DEFAULT NULL COMMENT '最后登录时间',
    last_login_ip   VARCHAR(64)  DEFAULT NULL COMMENT '最后登录IP',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username),
    UNIQUE KEY uk_email (email),
    UNIQUE KEY uk_phone (phone),
    KEY idx_dept_id (dept_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';
```

---

### 3.2 sys_role 角色表

| 字段 | 类型 | 允许空 | 说明 |
|---|---|---|---|
| `id` | BIGINT | 否 | 主键，雪花 ID |
| `role_code` | VARCHAR(64) | 否 | 角色编码，如 `ADMIN`、`AGENT`，唯一 |
| `role_name` | VARCHAR(64) | 否 | 角色显示名称 |
| `description` | VARCHAR(255) | 是 | 角色说明 |
| `data_scope` | TINYINT | 否 | 数据权限范围：1 全部 / 2 本部门 / 3 本部门及子部门 / 4 仅本人 |
| `status` | TINYINT | 否 | 状态：0 正常 / 1 禁用 |
| `sort_order` | INT | 否 | 排序 |
| `created_at` | DATETIME | 否 | 创建时间 |
| `updated_at` | DATETIME | 否 | 更新时间 |

**DDL：**

```sql
CREATE TABLE sys_role (
    id          BIGINT      NOT NULL COMMENT '主键ID',
    role_code   VARCHAR(64) NOT NULL COMMENT '角色编码',
    role_name   VARCHAR(64) NOT NULL COMMENT '角色名称',
    description VARCHAR(255) DEFAULT NULL COMMENT '角色说明',
    data_scope  TINYINT     NOT NULL DEFAULT 4 COMMENT '数据权限 1全部 2本部门 3本部门及子部门 4仅本人',
    status      TINYINT     NOT NULL DEFAULT 0 COMMENT '状态 0正常 1禁用',
    sort_order  INT         NOT NULL DEFAULT 0 COMMENT '排序',
    created_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_role_code (role_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色表';
```

---

### 3.3 sys_permission 权限表

| 字段 | 类型 | 允许空 | 说明 |
|---|---|---|---|
| `id` | BIGINT | 否 | 主键，雪花 ID |
| `parent_id` | BIGINT | 否 | 父级 ID，顶级为 0 |
| `perm_code` | VARCHAR(128) | 否 | 权限标识，如 `system:user:list`，唯一 |
| `perm_name` | VARCHAR(64) | 否 | 权限名称 |
| `type` | CHAR(1) | 否 | 类型：M 菜单 / B 按钮 / A 接口 |
| `path` | VARCHAR(255) | 是 | 前端路由路径（菜单类型） |
| `component` | VARCHAR(255) | 是 | 前端组件路径（菜单类型） |
| `icon` | VARCHAR(64) | 是 | 图标（菜单类型） |
| `sort_order` | INT | 否 | 排序 |
| `visible` | TINYINT | 否 | 是否显示：0 否 / 1 是 |
| `status` | TINYINT | 否 | 状态：0 正常 / 1 禁用 |
| `created_at` | DATETIME | 否 | 创建时间 |
| `updated_at` | DATETIME | 否 | 更新时间 |

**DDL：**

```sql
CREATE TABLE sys_permission (
    id          BIGINT       NOT NULL COMMENT '主键ID',
    parent_id   BIGINT       NOT NULL DEFAULT 0 COMMENT '父级ID，顶级为0',
    perm_code   VARCHAR(128) NOT NULL COMMENT '权限标识 如 system:user:list',
    perm_name   VARCHAR(64)  NOT NULL COMMENT '权限名称',
    type        CHAR(1)      NOT NULL COMMENT '类型 M菜单 B按钮 A接口',
    path        VARCHAR(255) DEFAULT NULL COMMENT '前端路由路径',
    component   VARCHAR(255) DEFAULT NULL COMMENT '前端组件路径',
    icon        VARCHAR(64)  DEFAULT NULL COMMENT '图标',
    sort_order  INT          NOT NULL DEFAULT 0 COMMENT '排序',
    visible     TINYINT      NOT NULL DEFAULT 1 COMMENT '是否显示 0否 1是',
    status      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态 0正常 1禁用',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_perm_code (perm_code),
    KEY idx_parent_id (parent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='权限表';
```

---

### 3.4 sys_user_role 用户-角色关联表

| 字段 | 类型 | 允许空 | 说明 |
|---|---|---|---|
| `id` | BIGINT | 否 | 主键 |
| `user_id` | BIGINT | 否 | 用户 ID |
| `role_id` | BIGINT | 否 | 角色 ID |
| `created_at` | DATETIME | 否 | 创建时间 |

**DDL：**

```sql
CREATE TABLE sys_user_role (
    id         BIGINT   NOT NULL COMMENT '主键ID',
    user_id    BIGINT   NOT NULL COMMENT '用户ID',
    role_id    BIGINT   NOT NULL COMMENT '角色ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_role (user_id, role_id),
    KEY idx_role_id (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户-角色关联表';
```

---

### 3.5 sys_role_permission 角色-权限关联表

| 字段 | 类型 | 允许空 | 说明 |
|---|---|---|---|
| `id` | BIGINT | 否 | 主键 |
| `role_id` | BIGINT | 否 | 角色 ID |
| `perm_id` | BIGINT | 否 | 权限 ID |
| `created_at` | DATETIME | 否 | 创建时间 |

**DDL：**

```sql
CREATE TABLE sys_role_permission (
    id         BIGINT   NOT NULL COMMENT '主键ID',
    role_id    BIGINT   NOT NULL COMMENT '角色ID',
    perm_id    BIGINT   NOT NULL COMMENT '权限ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_role_perm (role_id, perm_id),
    KEY idx_perm_id (perm_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色-权限关联表';
```

---

## 四、设计要点

1. **密码安全**：`password_hash` 只存 BCrypt / Argon2 哈希值，禁止明文及可逆加密。
2. **权限标识规范**：统一采用 `模块:资源:操作` 冒号分隔，如 `system:user:list`、`order:refund:approve`，后端用注解（如 `@RequiresPermission`）统一拦截鉴权。
3. **唯一索引防重复**：两张关联表均建立联合唯一索引，避免重复授权。
4. **数据权限**：通过 `sys_user.dept_id` + `sys_role.data_scope` 实现行级数据权限（全部 / 本部门 / 本部门及子部门 / 仅本人），用户不直接绑定权限。
5. **逻辑删除**：用户表用 `is_deleted` 做逻辑删除，避免关联数据丢失。
6. **缓存策略**：用户→角色→权限的解析结果缓存到 Redis，权限变更时主动失效对应 key；JWT 会话状态也放 Redis，与 RBAC 静态授权数据分离。
7. **会话与授权分离**：token / 会话不落在 RBAC 表中，保持授权数据的纯粹性。

---

## 五、待办 / 扩展

- [ ] 引入 `sys_dept` 部门表（如需完整数据权限树）
- [ ] 补充角色/权限的初始化 SQL（种子数据）
- [ ] 编写 Java 实体类（Entity）与 Mapper
- [ ] 设计鉴权接口（登录、授权查询、权限校验）
