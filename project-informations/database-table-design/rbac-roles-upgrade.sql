-- 三类角色权限矩阵升级脚本（超级管理员 / 管理员 / 普通用户）
-- 目标库：ai_customer_service（MySQL 8.0）
-- 可重复执行；依赖 rbac-menu-init.sql 已导入

SET NAMES utf8mb4;
USE ai_customer_service;

-- 1. 角色定义
-- data_scope：1=全部数据，4=仅本人数据
INSERT IGNORE INTO sys_role (id, role_code, role_name, description, data_scope, status, sort_order) VALUES
(1, 'ROLE_ADMIN',   '超级管理员', '全部导航 + 全部数据操作权限', 1, 0, 1),
(4, 'ROLE_MANAGER', '管理员',     '全部导航 + 全部数据只读，不可操作数据', 1, 0, 2),
(3, 'ROLE_USER',    '普通用户',   '仅授权导航 + 仅本人数据只读', 4, 0, 3);

UPDATE sys_role SET role_name = '超级管理员', data_scope = 1, description = '全部导航 + 全部数据操作权限' WHERE id = 1;
UPDATE sys_role SET role_name = '管理员',     data_scope = 1, description = '全部导航 + 全部数据只读，不可操作数据' WHERE id = 4;
UPDATE sys_role SET role_name = '普通用户',   data_scope = 4, description = '仅授权导航 + 仅本人数据只读' WHERE id = 3;

-- 2. 权限码（操作权限在 rbac-menu-init.sql 中已建：user:add / user:edit / user:delete）
-- 超级管理员(1)：全量菜单 + 全量操作权限，确保不缺
INSERT IGNORE INTO sys_role_permission (id, role_id, perm_id) VALUES
(101, 1, 1), (102, 1, 2), (103, 1, 3),
(104, 1, 11), (105, 1, 12), (107, 1, 14), (108, 1, 15), (109, 1, 16),
(110, 1, 21), (111, 1, 22), (112, 1, 23), (113, 1, 19),
(114, 1, 26), (115, 1, 27), (116, 1, 28), (117, 1, 29);
-- 角色管理（perm 26 菜单 + 27/28/29 新增/编辑/删除角色）：超级管理员与管理员均可使用，用于角色 CRUD、菜单权限分配与文档访问密级设置
-- 人工客服工作台（perm 13）为 ROLE_HUMAN_AGENT 角色专属，超管默认权限不包含、也不绑定；系统设置（perm 19）仅超管可见

-- 管理员(4)：全量导航（3 分组 + 6 页面），刻意【不分配】21/22/23 操作权限
INSERT IGNORE INTO sys_role_permission (id, role_id, perm_id) VALUES
(401, 4, 1), (402, 4, 2), (403, 4, 3),
(404, 4, 11), (405, 4, 12), (407, 4, 14), (408, 4, 15), (409, 4, 16),
(410, 4, 26), (411, 4, 27), (412, 4, 28), (413, 4, 29);
-- 管理员可新增/编辑/删除角色（角色专属权限仍不可分配：人工客服工作台/内部工具/系统设置）
DELETE FROM sys_role_permission WHERE role_id = 4 AND perm_id IN (21, 22, 23);
UPDATE sys_permission SET sort_order = 2 WHERE id = 26;
UPDATE sys_permission SET sort_order = 3 WHERE id = 16;
UPDATE sys_permission SET sort_order = 4 WHERE id = 19;

-- 普通用户(3)：仅授权导航（工作台、AI 智能客服、个人中心），无任何数据操作权限
DELETE FROM sys_role_permission WHERE role_id = 3;
INSERT IGNORE INTO sys_role_permission (id, role_id, perm_id) VALUES
(301, 3, 1), (302, 3, 11), (303, 3, 12), (304, 3, 16);

-- 3. 测试账号绑定三类角色
-- demo_test_1222  -> ROLE_ADMIN（超级管理员）
-- 15023427877     -> ROLE_MANAGER（管理员）
-- web_reg_test    -> ROLE_USER（普通用户）
DELETE FROM sys_user_role WHERE user_id IN (2135177738984865792, 2135179523862544384, 2135349272550555648);
INSERT IGNORE INTO sys_user_role (id, user_id, role_id) VALUES
(1, 2135177738984865792, 1),
(2, 2135179523862544384, 3),
(3, 2135349272550555648, 4);

-- 4. 角色文档访问密级 / 系统设置（应用启动时也会自动建表并补齐默认密级）
CREATE TABLE IF NOT EXISTS sys_role_doc_level (
  role_id BIGINT NOT NULL PRIMARY KEY,
  doc_level VARCHAR(4) NOT NULL DEFAULT 'L4' COMMENT '可访问文档最高密级：L1 最高，可访问该级及以下',
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色文档访问密级';
CREATE TABLE IF NOT EXISTS sys_setting (
  setting_key VARCHAR(64) NOT NULL PRIMARY KEY,
  setting_value VARCHAR(255) NULL,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统设置';
-- 文档访问密级默认值：超管 / 管理员可访问 L1~L4，其余角色仅 L4（已有配置不覆盖）
INSERT IGNORE INTO sys_role_doc_level (role_id, doc_level) VALUES
(1, 'L1'), (4, 'L1'), (2, 'L4'), (3, 'L4'), (5, 'L4');
-- 默认创建账户的角色：默认 ROLE_USER(3)，可在「系统设置」中修改
INSERT IGNORE INTO sys_setting (setting_key, setting_value) VALUES ('default_role_id', '3');

-- 5. 验证查询
SELECT u.username, r.role_code, r.role_name, r.data_scope, COUNT(p.id) AS perm_count
FROM sys_user u
JOIN sys_user_role ur ON ur.user_id = u.id
JOIN sys_role r ON r.id = ur.role_id
LEFT JOIN sys_role_permission rp ON rp.role_id = r.id
LEFT JOIN sys_permission p ON p.id = rp.perm_id AND p.status = 0
GROUP BY u.id, u.username, r.role_code, r.role_name, r.data_scope;
