package com.rootbridge.zhixiang.userpermissions.entity;

import java.util.Date;
import lombok.Data;

/** 用户列表视图（不暴露 password_hash） */
@Data
public class UserVO {

    private Long id;
    private String username;
    private String nickname;
    private String email;
    private String phone;
    private Byte status;
    private Long deptId;
    private Date createdAt;
    private String roleName;
    /** 角色 ID 列表（逗号分隔），供超级管理员分配角色时回显 */
    private String roleIds;
}
