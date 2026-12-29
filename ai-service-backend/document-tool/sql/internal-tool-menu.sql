-- 「内部工具」菜单与权限授权脚本
-- 目标库：ai_customer_service（MySQL 8.0），依赖 rbac-menu-init.sql / rbac-roles-upgrade.sql
-- 可重复执行；仅授予 ROLE_ADMIN（超级管理员，id=1）与 ROLE_MANAGER（管理员，id=4）

SET NAMES utf8mb4;
USE ai_customer_service;

INSERT IGNORE INTO sys_permission
(id, parent_id, perm_code, perm_name, type, path, component, icon, sort_order, visible, status) VALUES
(4,  0,  'group:internal_tool',       '内部工具',     'M', NULL,                              NULL,                                   'Tools',    4, 1, 0),
(17, 4,  'internal:doc-chunker:view', '文档提取切块', 'M', '/internal-tools/doc-chunker',    'internal-tools/doc-chunker/index',     'Document', 1, 1, 0),
(24, 17, 'internal:doc-chunker:use',  '使用文档切块', 'B', NULL,                              NULL,                                   NULL,       1, 0, 0),
(18, 4,  'internal:rag-knowledge:view', 'RAG知识管理', 'M', '/internal-tools/rag-knowledge', 'internal-tools/rag-knowledge/index',   'Collection', 2, 1, 0),
(25, 18, 'internal:rag-knowledge:manage', '管理RAG知识库', 'B', NULL,                          NULL,                                   NULL,       1, 0, 0);

-- 仅超级管理员(1)与管理员(4)可用；清理其他角色的误授权
DELETE FROM sys_role_permission WHERE perm_id IN (4, 17, 24, 18, 25) AND role_id NOT IN (1, 4);

INSERT IGNORE INTO sys_role_permission (id, role_id, perm_id) VALUES
(501, 1, 4), (502, 1, 17), (503, 1, 24), (507, 1, 18), (508, 1, 25),   -- ROLE_ADMIN 超级管理员
(504, 4, 4), (505, 4, 17), (506, 4, 24), (509, 4, 18), (510, 4, 25);   -- ROLE_MANAGER 管理员

-- 验证
SELECT r.role_code, r.role_name, p.perm_code, p.perm_name
FROM sys_role_permission rp
JOIN sys_role r ON r.id = rp.role_id
JOIN sys_permission p ON p.id = rp.perm_id
WHERE p.id IN (4, 17, 24, 18, 25)
ORDER BY r.id, p.id;
