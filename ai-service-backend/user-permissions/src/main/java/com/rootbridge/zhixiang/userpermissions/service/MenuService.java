package com.rootbridge.zhixiang.userpermissions.service;

import com.rootbridge.zhixiang.userpermissions.entity.UserMenuVO;

public interface MenuService {

    /** 按 userId 查询 RBAC 五表，拼装菜单树 + 权限码 + 角色编码 */
    UserMenuVO getUserMenus(Long userId);
}
