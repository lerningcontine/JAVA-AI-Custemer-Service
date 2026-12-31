package com.rootbridge.zhixiang.userpermissions.support;

import com.rootbridge.zhixiang.userpermissions.entity.SysPermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 角色专属权限：超级管理员（ROLE_ADMIN）默认拥有全部启用权限，但不自动包含这里的权限项。
 * <p>
 * 「人工客服工作台」（human-service:view）是人工客服角色（ROLE_HUMAN_AGENT）的专属工作台：
 * 即使以超级管理员角色进入，菜单与权限码中也不出现该项（超管需要接待客户时，可切换到
 * 「人工客服」角色进入；超管仍可切换任意启用角色）。
 */
public final class RoleExclusivePermissions {

    /** 超管「默认全部权限」中需要排除的权限码 */
    private static final Set<String> EXCLUDED_FROM_ADMIN_DEFAULT = Set.of("human-service:view");

    private RoleExclusivePermissions() {
    }

    /** 过滤超管默认权限：剔除角色专属权限项 */
    public static List<SysPermission> filterForAdmin(List<SysPermission> permissions) {
        List<SysPermission> result = new ArrayList<>();
        if (permissions == null) {
            return result;
        }
        for (SysPermission p : permissions) {
            if (p == null) {
                continue;
            }
            String code = p.getPermCode();
            if (code == null || !EXCLUDED_FROM_ADMIN_DEFAULT.contains(code)) {
                result.add(p);
            }
        }
        return result;
    }
}
