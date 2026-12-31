package com.rootbridge.zhixiang.userpermissions.support;

import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 角色扩展数据访问：角色文档访问密级（sys_role_doc_level）、系统设置（sys_setting）
 * 以及角色-权限关联的批量写入。表在启动时自动创建（CREATE TABLE IF NOT EXISTS），
 * 并为尚无密级配置的角色补齐默认值：ROLE_ADMIN / ROLE_MANAGER 默认可访问 L1，其余角色默认 L4。
 */
@Repository
public class RoleExtRepository {

    /** 系统设置键：默认创建账户的角色 ID */
    public static final String KEY_DEFAULT_ROLE_ID = "default_role_id";

    private final JdbcTemplate jdbc;

    public RoleExtRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    public void init() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS sys_role_doc_level ("
                + "role_id BIGINT NOT NULL PRIMARY KEY, "
                + "doc_level VARCHAR(4) NOT NULL DEFAULT 'L4' COMMENT '兼容字段：可访问等级中的最高等级（L1~L4）', "
                + "doc_levels VARCHAR(32) NULL COMMENT '可访问文档等级集合，逗号分隔，如 L3,L4', "
                + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色文档访问等级'");
        // 兼容旧表：补齐 doc_levels 列（已存在时忽略）
        Integer hasLevels = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() "
                        + "AND TABLE_NAME = 'sys_role_doc_level' AND COLUMN_NAME = 'doc_levels'", Integer.class);
        if (hasLevels == null || hasLevels == 0) {
            jdbc.execute("ALTER TABLE sys_role_doc_level ADD COLUMN doc_levels VARCHAR(32) NULL "
                    + "COMMENT '可访问文档等级集合，逗号分隔，如 L3,L4' AFTER doc_level");
        }
        jdbc.execute("CREATE TABLE IF NOT EXISTS sys_setting ("
                + "setting_key VARCHAR(64) NOT NULL PRIMARY KEY, "
                + "setting_value VARCHAR(255) NULL, "
                + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统设置'");
        // 只为尚无记录的角色补默认等级，不覆盖管理员已保存的配置
        jdbc.update("INSERT IGNORE INTO sys_role_doc_level (role_id, doc_level) "
                + "SELECT id, CASE WHEN role_code IN ('ROLE_ADMIN', 'ROLE_MANAGER') THEN 'L1' ELSE 'L4' END FROM sys_role");
        // 旧「最高密级」迁移为显式等级集合：L1→L1,L2,L3,L4；L2→L2,L3,L4；L3→L3,L4；L4→L4。
        // 仅填充 doc_levels 为空的行，之后显式保存的集合（如仅 L2）不会再被展开。
        jdbc.update("UPDATE sys_role_doc_level SET doc_levels = CASE UPPER(TRIM(doc_level)) "
                + "WHEN 'L1' THEN 'L1,L2,L3,L4' WHEN 'L2' THEN 'L2,L3,L4' WHEN 'L3' THEN 'L3,L4' ELSE 'L4' END "
                + "WHERE doc_levels IS NULL OR TRIM(doc_levels) = ''");
    }

    // ==================== 角色文档访问等级 ====================

    /** 读取角色的可访问等级集合（显式集合；缺失非法时返回 null，由业务层兜底） */
    public List<String> getDocLevels(Long roleId) {
        if (roleId == null) {
            return null;
        }
        List<String> list = jdbc.queryForList(
                "SELECT doc_levels FROM sys_role_doc_level WHERE role_id = ?", String.class, roleId);
        if (list.isEmpty()) {
            return null;
        }
        List<String> parsed = DocLevels.parse(list.get(0));
        if (parsed != null) {
            return parsed;
        }
        // 极端兜底：doc_levels 为空时按旧 doc_level 展开
        List<String> legacy = jdbc.queryForList(
                "SELECT doc_level FROM sys_role_doc_level WHERE role_id = ?", String.class, roleId);
        return legacy.isEmpty() ? null : DocLevels.expand(legacy.get(0));
    }

    public Map<Long, List<String>> allDocLevels() {
        Map<Long, List<String>> map = new HashMap<>();
        jdbc.query("SELECT role_id, doc_levels, doc_level FROM sys_role_doc_level",
                rs -> {
                    List<String> parsed = DocLevels.parse(rs.getString("doc_levels"));
                    if (parsed == null) {
                        parsed = DocLevels.expand(rs.getString("doc_level"));
                    }
                    map.put(rs.getLong("role_id"), parsed);
                });
        return map;
    }

    /** 保存角色的可访问等级集合；doc_level 兼容写入集合中的最高等级 */
    public void saveDocLevels(Long roleId, List<String> levels) {
        String csv = DocLevels.join(levels);
        String highest = DocLevels.highest(levels);
        jdbc.update("INSERT INTO sys_role_doc_level (role_id, doc_level, doc_levels) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE doc_level = VALUES(doc_level), doc_levels = VALUES(doc_levels)",
                roleId, highest, csv);
    }

    /** 兼容旧调用：按单个「最高密级」保存为展开后的等级集合 */
    public void saveDocLevel(Long roleId, String docLevel) {
        saveDocLevels(roleId, DocLevels.expand(docLevel));
    }

    public void deleteDocLevel(Long roleId) {
        jdbc.update("DELETE FROM sys_role_doc_level WHERE role_id = ?", roleId);
    }

    // ==================== 系统设置 ====================

    public String getSetting(String key) {
        List<String> list = jdbc.queryForList(
                "SELECT setting_value FROM sys_setting WHERE setting_key = ?", String.class, key);
        return list.isEmpty() ? null : list.get(0);
    }

    public void saveSetting(String key, String value) {
        jdbc.update("INSERT INTO sys_setting (setting_key, setting_value) VALUES (?, ?) "
                + "ON DUPLICATE KEY UPDATE setting_value = VALUES(setting_value)", key, value);
    }

    // ==================== 角色-权限关联 / 用户统计 ====================

    /** 覆盖式替换角色的权限绑定（仅写菜单与按钮，分组节点无需绑定） */
    public void replaceRolePermissions(Long roleId, List<Long> permIds) {
        jdbc.update("DELETE FROM sys_role_permission WHERE role_id = ?", roleId);
        if (permIds == null || permIds.isEmpty()) {
            return;
        }
        List<Object[]> args = new ArrayList<>();
        for (Long permId : permIds) {
            args.add(new Object[]{cn.hutool.core.util.IdUtil.getSnowflakeNextId(), roleId, permId});
        }
        jdbc.batchUpdate("INSERT INTO sys_role_permission (id, role_id, perm_id) VALUES (?, ?, ?)", args);
    }

    public int countUsersByRole(Long roleId) {
        // 只统计未删除的用户：逻辑删除的账号不再占用角色，允许删除角色
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_user_role ur JOIN sys_user u ON u.id = ur.user_id "
                        + "WHERE ur.role_id = ? AND u.is_deleted = 0", Integer.class, roleId);
        return count == null ? 0 : count;
    }

    public void deleteRolePermissions(Long roleId) {
        jdbc.update("DELETE FROM sys_role_permission WHERE role_id = ?", roleId);
    }
}
