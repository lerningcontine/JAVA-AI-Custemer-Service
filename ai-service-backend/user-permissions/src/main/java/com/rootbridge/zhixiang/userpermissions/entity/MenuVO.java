package com.rootbridge.zhixiang.userpermissions.entity;

import java.util.ArrayList;
import java.util.List;
import lombok.Data;

/** 动态菜单树节点：一级为分组，二级为页面菜单 */
@Data
public class MenuVO {

    private Long id;
    private Long parentId;
    private String path;
    private String component;
    private String title;
    private String icon;
    private String permCode;
    private Integer sortOrder;
    private List<MenuVO> children = new ArrayList<>();
}
