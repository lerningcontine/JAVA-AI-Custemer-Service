package com.rootbridge.zhixiang.userpermissions.service;

import java.util.List;

/** 基于 RBAC 五表的授权与数据范围判定 */
public interface AuthzService {

    /** 数据范围：1=全部数据，4=仅本人数据（未指定角色时取该用户所有角色中最严格的） */
    Integer getDataScope(Long userId);

    /** 按当前登录所选角色计算数据范围（roleId 为空时合并全部角色，兼容旧 token） */
    Integer getDataScope(Long userId, Long roleId);

    /** 用户的权限码集合（含菜单/按钮/接口），未指定角色时合并全部角色 */
    List<String> getPermissions(Long userId);

    /** 按当前登录所选角色计算权限码集合；超级管理员（ROLE_ADMIN）默认拥有全部权限 */
    List<String> getPermissions(Long userId, Long roleId);

    /** 用户的角色编码集合 */
    List<String> getRoles(Long userId);

    /** 按当前登录所选角色返回角色编码（仅该角色）；roleId 为空时返回全部角色 */
    List<String> getRoles(Long userId, Long roleId);

    /** 校验是否具备指定操作权限码，不满足抛出 AccessDeniedException(403) */
    void requirePermission(Long userId, String permCode);

    /** 按当前所选角色校验操作权限码；超级管理员默认放行 */
    void requirePermission(Long userId, Long roleId, String permCode);
}
