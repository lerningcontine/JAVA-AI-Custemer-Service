package com.rootbridge.zhixiang.userpermissions.entity;

import java.util.ArrayList;
import java.util.List;
import lombok.Data;

/** 动态菜单接口响应体 */
@Data
public class UserMenuVO {

    private List<MenuVO> menus = new ArrayList<>();
    private List<String> permissions = new ArrayList<>();
    private List<String> roles = new ArrayList<>();
    /** 当前进入系统所选角色（旧 token 未携带角色时为空） */
    private RoleVO currentRole;
}
