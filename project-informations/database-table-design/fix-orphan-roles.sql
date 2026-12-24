-- 存量无角色账号补绑默认角色（ROLE_USER, id=3）
-- 目标库：ai_customer_service（MySQL 8.0）；可重复执行
-- 背景：早期注册/管理端新增用户未写 sys_user_role，导致登录后菜单为空、落到 404

SET NAMES utf8mb4;
USE ai_customer_service;

-- 为所有未绑定任何【有效角色】的未删除用户补绑 ROLE_USER
-- id 用 UUID 前 15 位十六进制转十进制生成 BIGINT（最大约 1.15e18，不溢出），配合 uk_user_role 幂等
INSERT IGNORE INTO sys_user_role (id, user_id, role_id, created_at)
SELECT CAST(CONV(LEFT(REPLACE(UUID(), '-', ''), 15), 16, 10) AS UNSIGNED),
       u.id,
       3,
       NOW()
FROM sys_user u
WHERE u.is_deleted = 0
  AND NOT EXISTS (
      SELECT 1
      FROM sys_user_role ur
      JOIN sys_role r ON r.id = ur.role_id AND r.status = 0
      WHERE ur.user_id = u.id
  );

-- 验证：确认已无无角色账号
SELECT u.id, u.username, GROUP_CONCAT(r.role_code) AS roles
FROM sys_user u
LEFT JOIN sys_user_role ur ON ur.user_id = u.id
LEFT JOIN sys_role r ON r.id = ur.role_id AND r.status = 0
WHERE u.is_deleted = 0
GROUP BY u.id, u.username
ORDER BY u.id;
