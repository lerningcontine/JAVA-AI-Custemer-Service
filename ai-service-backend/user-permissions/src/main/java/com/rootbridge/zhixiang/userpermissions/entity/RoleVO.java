package com.rootbridge.zhixiang.userpermissions.entity;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 角色信息：登录后供前端展示与选择进入系统的角色；角色管理页额外使用 docLevel / permIds 等字段 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RoleVO {

    private Long roleId;
    private String roleCode;
    private String roleName;
    private String description;
    private Integer dataScope;

    // ===== 角色管理使用（登录响应的角色列表中不填充） =====
    /** 可访问文档等级集合（L1~L4 的任意子集，如 ["L3","L4"]）；超级管理员为全部等级 */
    private List<String> docLevels;
    /** 兼容字段：可访问等级中的最高等级（L1 最高 ~ L4 最低），等同于旧版「文档访问密级」 */
    private String docLevel;
    /** 已绑定的权限 ID（菜单与按钮） */
    private List<Long> permIds;
    /** 是否系统内置角色（内置角色不可删除、不可修改编码） */
    private Boolean builtin;
    /** 绑定该角色的用户数 */
    private Integer userCount;
    /** 状态：0 正常，1 停用 */
    private Integer status;
    /** 排序号 */
    private Integer sortOrder;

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
