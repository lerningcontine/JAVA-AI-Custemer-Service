package com.rootbridge.zhixiang.userpermissions.service.impl;

import com.rootbridge.zhixiang.userpermissions.entity.SysPermission;
import com.rootbridge.zhixiang.userpermissions.entity.SysRole;
import com.rootbridge.zhixiang.userpermissions.exception.AccessDeniedException;
import com.rootbridge.zhixiang.userpermissions.mapper.SysPermissionMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysRoleMapper;
import com.rootbridge.zhixiang.userpermissions.service.AuthzService;
import com.rootbridge.zhixiang.userpermissions.support.RoleExclusivePermissions;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class AuthzServiceImpl implements AuthzService {

    private static final String ADMIN_ROLE_CODE = "ROLE_ADMIN";

    @Autowired
    private SysPermissionMapper permissionMapper; // 权限数据库

    @Autowired
    private SysRoleMapper roleMapper; //角色库

    @Override
    public Integer getDataScope(Long userId) {
        return getDataScope(userId, null);
    }

    @Override
    public Integer getDataScope(Long userId, Long roleId) {
        if (roleId != null) {
            SysRole role = resolveSelectedRole(userId, roleId);
            if (role == null) {
                return 4;
            }
            return role.getDataScope() == null ? 4 : role.getDataScope().intValue();
        }
        if (roleMapper.countUserRoleByCode(userId, ADMIN_ROLE_CODE) > 0) {
            return 1;
        }
        Integer scope = roleMapper.selectMinDataScopeByUserId(userId);
        return scope == null ? 4 : scope;
    }

    @Override
    public List<String> getPermissions(Long userId) {
        return getPermissions(userId, null);
    }

    @Override
    public List<String> getPermissions(Long userId, Long roleId) {
        if (userId == null) {
            return new ArrayList<>();
        }
        List<SysPermission> perms;
        if (roleId != null) {
            SysRole role = resolveSelectedRole(userId, roleId);
            if (role == null) {
                return new ArrayList<>();
            }
            perms = ADMIN_ROLE_CODE.equals(role.getRoleCode())
                    ? RoleExclusivePermissions.filterForAdmin(permissionMapper.selectAllActive())
                    : permissionMapper.selectByRoleId(roleId);
        } else if (roleMapper.countUserRoleByCode(userId, ADMIN_ROLE_CODE) > 0) {
            // 超级管理员默认拥有所有权限（人工客服工作台等角色专属权限除外）
            perms = RoleExclusivePermissions.filterForAdmin(permissionMapper.selectAllActive());
        } else {
            perms = permissionMapper.selectByUserId(userId);
        }
        List<String> codes = new ArrayList<>();
        for (SysPermission p : perms) {
            if (p.getPermCode() != null && !p.getPermCode().isEmpty()) {
                codes.add(p.getPermCode());
            }
        }
        return codes;
    }

    @Override
    public List<String> getRoles(Long userId) {
        return getRoles(userId, null);
    }

    @Override
    public List<String> getRoles(Long userId, Long roleId) {
        if (roleId != null) {
            SysRole role = resolveSelectedRole(userId, roleId);
            List<String> codes = new ArrayList<>();
            if (role != null && role.getRoleCode() != null) {
                codes.add(role.getRoleCode());
            }
            return codes;
        }
        return roleMapper.selectRoleCodesByUserId(userId);
    }

    @Override
    public void requirePermission(Long userId, String permCode) {
        requirePermission(userId, null, permCode);
    }

    @Override
    public void requirePermission(Long userId, Long roleId, String permCode) {
        if (userId == null || !getPermissions(userId, roleId).contains(permCode)) {
            throw new AccessDeniedException("当前角色无数据操作权限：" + permCode);
        }
    }

    /** 选定的角色必须存在、启用且属于当前用户；超级管理员可切换任意正常角色 */
    private SysRole resolveSelectedRole(Long userId, Long roleId) {
        SysRole role = roleMapper.selectByPrimaryKey(roleId);
        if (role == null || !Byte.valueOf((byte) 0).equals(role.getStatus())) {
            return null;
        }
        if (roleMapper.countUserRole(userId, roleId) > 0) {
            return role;
        }
        if (roleMapper.countUserRoleByCode(userId, ADMIN_ROLE_CODE) > 0) {
            return role;
        }
        return null;
    }
}
