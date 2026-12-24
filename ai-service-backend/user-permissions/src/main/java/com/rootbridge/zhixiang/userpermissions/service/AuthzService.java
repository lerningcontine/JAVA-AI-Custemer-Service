package com.rootbridge.zhixiang.userpermissions.service;

import java.util.List;

/** 基于 RBAC 五表的授权与数据范围判定 */
public interface AuthzService {

    /** 数据范围：1=全部数据，4=仅本人数据（取该用户所有角色中最严格的） */
    Integer getDataScope(Long userId);

    /** 用户的权限码集合（含菜单/按钮/接口） */
    List<String> getPermissions(Long userId);

    /** 用户的角色编码集合 */
    List<String> getRoles(Long userId);

    /** 校验是否具备指定操作权限码，不满足抛出 AccessDeniedException(403) */
    void requirePermission(Long userId, String permCode);
}
