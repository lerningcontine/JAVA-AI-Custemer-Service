-- 用户与权限模块 RBAC 建表脚本
-- 项目：AI-Customer-Service-Java / User-Permissions
-- 目标库：ai_customer_service  (MySQL 8.0 / utf8mb4)
-- 说明：来源 user-table.md 第三部分表结构详解；加 IF NOT EXISTS 支持重复执行

SET NAMES utf8mb4;
USE ai_customer_service;

-- 1. 用户表
CREATE TABLE IF NOT EXISTS sys_user (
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

-- 2. 角色表
CREATE TABLE IF NOT EXISTS sys_role (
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

-- 3. 权限表
CREATE TABLE IF NOT EXISTS sys_permission (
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

-- 4. 用户-角色关联表
CREATE TABLE IF NOT EXISTS sys_user_role (
    id         BIGINT   NOT NULL COMMENT '主键ID',
    user_id    BIGINT   NOT NULL COMMENT '用户ID',
    role_id    BIGINT   NOT NULL COMMENT '角色ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_role (user_id, role_id),
    KEY idx_role_id (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户-角色关联表';

-- 5. 角色-权限关联表
CREATE TABLE IF NOT EXISTS sys_role_permission (
    id         BIGINT   NOT NULL COMMENT '主键ID',
    role_id    BIGINT   NOT NULL COMMENT '角色ID',
    perm_id    BIGINT   NOT NULL COMMENT '权限ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_role_perm (role_id, perm_id),
    KEY idx_perm_id (perm_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色-权限关联表';
