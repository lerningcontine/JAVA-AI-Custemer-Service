-- RBAC 菜单与角色初始化数据（动态菜单模块）
-- 目标库：ai_customer_service（MySQL 8.0）
-- 说明：使用 INSERT IGNORE，支持重复执行；id 采用固定值便于维护关联关系

SET NAMES utf8mb4;
USE ai_customer_service;

-- 1. 角色
INSERT IGNORE INTO sys_role (id, role_code, role_name, description, data_scope, status, sort_order) VALUES
(1, 'ROLE_ADMIN', '超级管理员', '拥有全部菜单与操作权限（人工客服工作台等角色专属权限除外，需切换到对应角色）', 1, 0, 1),
(2, 'ROLE_CUSTOMER_SERVICE', '客服', '客服中心权限（不含人工客服工作台）', 4, 0, 2),
(3, 'ROLE_USER', '普通用户', '基础工作台与 AI 对话权限', 4, 0, 3),
(5, 'ROLE_HUMAN_AGENT', '人工客服', '仅人工客服工作台权限（不开放 AI 智能客服提问）', 4, 0, 4);

-- 2. 权限（M=菜单分组/页面，B=按钮，A=接口）
-- 一级 parent_id=0 为侧边栏分组，二级为具体页面菜单
INSERT IGNORE INTO sys_permission
(id, parent_id, perm_code, perm_name, type, path, component, icon, sort_order, visible, status) VALUES
-- 分组
(1, 0, 'group:overview', '概览', 'M', NULL, NULL, NULL, 1, 1, 0),
(2, 0, 'group:service', '客服中心', 'M', NULL, NULL, NULL, 2, 1, 0),
(3, 0, 'group:system', '系统管理', 'M', NULL, NULL, NULL, 3, 1, 0),
-- 页面菜单
(11, 1, 'dashboard:view', '工作台', 'M', '/dashboard', 'dashboard/index', 'House', 1, 1, 0),
(12, 2, 'ai-chat:view', 'AI 智能客服', 'M', '/ai-chat', 'ai-chat/index', 'ChatDotRound', 1, 1, 0),
(13, 2, 'human-service:view', '人工客服', 'M', '/human-service', 'human-service/index', 'Service', 2, 1, 0),
(14, 2, 'sessions:view', '会话记录', 'M', '/sessions', 'sessions/index', 'Tickets', 3, 1, 0),
(15, 3, 'user:list', '用户管理', 'M', '/user-manage', 'user-manage/index', 'User', 1, 1, 0),
(26, 3, 'role:list', '角色管理', 'M', '/role-manage', 'role-manage/index', 'UserFilled', 2, 1, 0),
(16, 3, 'profile:view', '个人中心', 'M', '/profile', 'profile/index', 'Setting', 3, 1, 0),
(19, 3, 'system-settings:view', '系统设置', 'M', '/system-settings', 'system-settings/index', 'Operation', 4, 1, 0),
-- 按钮权限（仅收集 perm_code，不生成菜单）
(21, 15, 'user:add', '新增用户', 'B', NULL, NULL, NULL, 1, 0, 0),
(22, 15, 'user:edit', '编辑用户', 'B', NULL, NULL, NULL, 2, 0, 0),
(23, 15, 'user:delete', '删除用户', 'B', NULL, NULL, NULL, 3, 0, 0),
(27, 26, 'role:add', '新增角色', 'B', NULL, NULL, NULL, 1, 0, 0),
(28, 26, 'role:edit', '编辑角色', 'B', NULL, NULL, NULL, 2, 0, 0),
(29, 26, 'role:delete', '删除角色', 'B', NULL, NULL, NULL, 3, 0, 0);

-- 3. 角色-权限关联
INSERT IGNORE INTO sys_role_permission (id, role_id, perm_id) VALUES
-- 超级管理员：全部（不含角色专属的人工客服工作台，超管需切换到「人工客服」角色进入）
(101, 1, 1), (102, 1, 2), (103, 1, 3),
(104, 1, 11), (105, 1, 12), (107, 1, 14), (108, 1, 15), (109, 1, 16),
(110, 1, 21), (111, 1, 22), (112, 1, 23), (113, 1, 19),
(114, 1, 26), (115, 1, 27), (116, 1, 28), (117, 1, 29),
-- 客服：概览 + 客服中心（不含人工客服工作台，工作台仅 ROLE_HUMAN_AGENT 角色可见） + 个人中心
(201, 2, 1), (202, 2, 2),
(203, 2, 11), (204, 2, 12), (206, 2, 14), (207, 2, 16),
-- 普通用户：工作台 + AI 对话 + 个人中心
(301, 3, 1),
(302, 3, 11), (303, 3, 12), (304, 3, 16),
-- 人工客服：仅人工客服工作台（不授予 ai-chat:view，不能向 AI 提问）
(501, 5, 13);
-- 管理员(ROLE_MANAGER, id=4)：全量导航（含角色管理读/写按钮，可处理角色与文档权限），不含用户增删改等写权限

-- 4. 用户-角色关联（绑定库中已有 3 个测试用户）
INSERT IGNORE INTO sys_user_role (id, user_id, role_id) VALUES
(1, 2135177738984865792, 1),   -- demo_test_1222 → 超级管理员
(2, 2135179523862544384, 3),   -- web_reg_test   → 普通用户
(3, 2135349272550555648, 2);   -- 15023427877    → 客服

-- 5. 验证查询
SELECT u.username, r.role_code, COUNT(p.id) AS perm_count
FROM sys_user u
LEFT JOIN sys_user_role ur ON ur.user_id = u.id
LEFT JOIN sys_role r ON r.id = ur.role_id
LEFT JOIN sys_role_permission rp ON rp.role_id = r.id
LEFT JOIN sys_permission p ON p.id = rp.perm_id AND p.status = 0
GROUP BY u.id, u.username, r.role_code;
