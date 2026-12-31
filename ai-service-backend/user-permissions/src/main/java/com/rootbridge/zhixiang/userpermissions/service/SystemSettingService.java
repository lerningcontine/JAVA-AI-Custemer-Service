package com.rootbridge.zhixiang.userpermissions.service;

import com.rootbridge.zhixiang.userpermissions.entity.SysRole;
import com.rootbridge.zhixiang.userpermissions.mapper.SysRoleMapper;
import com.rootbridge.zhixiang.userpermissions.support.RoleExtRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 系统设置读取：目前包含「默认创建账户的角色」。
 * 设置值持久化在 sys_setting（键 default_role_id），未配置或配置的角色不可用时回退到配置文件 default.role-id。
 */
@Service
public class SystemSettingService {

    private final RoleExtRepository extRepository;
    private final SysRoleMapper roleMapper;

    /** 配置文件兜底值：新注册 / 未指定角色的新用户默认绑定 ROLE_USER(3) */
    @Value("${default.role-id:3}")
    private Long configDefaultRoleId;

    public SystemSettingService(RoleExtRepository extRepository, SysRoleMapper roleMapper) {
        this.extRepository = extRepository;
        this.roleMapper = roleMapper;
    }

    /** 默认创建账户的角色 ID：优先数据库设置，角色不存在/已停用时回退配置文件默认值 */
    public Long getDefaultRoleId() {
        String saved = extRepository.getSetting(RoleExtRepository.KEY_DEFAULT_ROLE_ID);
        if (saved != null && !saved.isBlank()) {
            try {
                Long roleId = Long.valueOf(saved.trim());
                SysRole role = roleMapper.selectByPrimaryKey(roleId);
                if (role != null && Byte.valueOf((byte) 0).equals(role.getStatus())) {
                    return roleId;
                }
            } catch (NumberFormatException ignored) {
                // 脏数据回退配置文件默认值
            }
        }
        return configDefaultRoleId == null ? 3L : configDefaultRoleId;
    }

    /** 配置文件中的默认角色 ID（用于前端展示「恢复默认」参考） */
    public Long getConfigDefaultRoleId() {
        return configDefaultRoleId == null ? 3L : configDefaultRoleId;
    }

    public void saveDefaultRoleId(Long roleId) {
        extRepository.saveSetting(RoleExtRepository.KEY_DEFAULT_ROLE_ID, String.valueOf(roleId));
    }
}
