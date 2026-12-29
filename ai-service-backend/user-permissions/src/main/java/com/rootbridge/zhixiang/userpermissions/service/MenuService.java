package com.rootbridge.zhixiang.userpermissions.service;

import com.rootbridge.zhixiang.userpermissions.entity.UserMenuVO;

public interface MenuService {

    /** 按 userId 查询 RBAC 五表，拼装菜单树 + 权限码 + 角色编码（未指定角色时合并该用户全部角色） */
    UserMenuVO getUserMenus(Long userId);

    /** 按选定的单个角色计算菜单与权限；ROLE_ADMIN 默认拥有全部权限 */
    UserMenuVO getUserMenus(Long userId, Long roleId);
}
