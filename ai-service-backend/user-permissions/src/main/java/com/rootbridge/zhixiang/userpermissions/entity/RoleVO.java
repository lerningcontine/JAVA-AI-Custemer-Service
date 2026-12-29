package com.rootbridge.zhixiang.userpermissions.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 角色简要信息：登录后供前端展示与选择进入系统的角色 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RoleVO {

    private Long roleId;
    private String roleCode;
    private String roleName;
    private String description;
    private Integer dataScope;

    public static RoleVO of(SysRole role) {
        if (role == null) {
            return null;
        }
        RoleVO vo = new RoleVO();
        vo.setRoleId(role.getId());
        vo.setRoleCode(role.getRoleCode());
        vo.setRoleName(role.getRoleName());
        vo.setDescription(role.getDescription());
        vo.setDataScope(role.getDataScope() == null ? null : role.getDataScope().intValue());
        return vo;
    }
}
