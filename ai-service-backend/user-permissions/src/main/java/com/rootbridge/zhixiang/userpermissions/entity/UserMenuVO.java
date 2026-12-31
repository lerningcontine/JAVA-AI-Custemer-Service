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
    /** 兼容字段：当前所选角色可访问等级中的最高等级（L1~L4） */
    private String docLevel;
    /** 当前所选角色可访问文档等级集合（L1~L4 任意子集）；未携带所选角色时取用户全部正常角色的并集 */
    private List<String> docLevels;
}
