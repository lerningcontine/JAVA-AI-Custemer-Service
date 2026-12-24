package com.rootbridge.zhixiang.userpermissions.service.impl;

import com.rootbridge.zhixiang.userpermissions.entity.SysPermission;
import com.rootbridge.zhixiang.userpermissions.exception.AccessDeniedException;
import com.rootbridge.zhixiang.userpermissions.mapper.SysPermissionMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysRoleMapper;
import com.rootbridge.zhixiang.userpermissions.service.AuthzService;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class AuthzServiceImpl implements AuthzService {

    @Autowired
    private SysPermissionMapper permissionMapper; // 权限数据库

    @Autowired
    private SysRoleMapper roleMapper; //角色库

    @Override
    public Integer getDataScope(Long userId) {
        Integer scope = roleMapper.selectMinDataScopeByUserId(userId);
        return scope == null ? 4 : scope;
    }

    @Override
    public List<String> getPermissions(Long userId) {
        List<String> codes = new ArrayList<>();
        for (SysPermission p : permissionMapper.selectByUserId(userId)) {
            if (p.getPermCode() != null && !p.getPermCode().isEmpty()) {
                codes.add(p.getPermCode());
            }
        }
        return codes;
    }

    @Override
    public List<String> getRoles(Long userId) {
        return roleMapper.selectRoleCodesByUserId(userId);
    }

    @Override
    public void requirePermission(Long userId, String permCode) {
        if (userId == null || !getPermissions(userId).contains(permCode)) {
            throw new AccessDeniedException("当前角色无数据操作权限：" + permCode);
        }
    }
}
