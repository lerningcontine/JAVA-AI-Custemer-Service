package com.rootbridge.zhixiang.userpermissions.exception;

/** 角色无数据操作权限 */
public class AccessDeniedException extends RuntimeException {

    public AccessDeniedException(String message) {
        super(message);
    }
}
