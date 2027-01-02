package com.rootbridge.zhixiang.aiservioce.security;

/**
 * 网关 / 内部服务之间传递身份与权限的请求头 / 请求属性名。
 * 统一常量，避免 Filter、Controller、Resolver 各处硬编码字符串导致不一致。
 */
public final class GatewayHeaders {

    /** 网关注入的用户 ID（请求头） */
    public static final String USER_ID = "X-User-Id";
    /** 网关注入的当前所选角色 ID（请求头） */
    public static final String ROLE_ID = "X-Role-Id";
    /** 网关注入的当前所选角色编码（请求头，权限服务不可用时兜底） */
    public static final String ROLE_CODE = "X-Role-Code";

    /** 鉴权后写入的请求属性：当前所选角色的角色编码（逗号分隔） */
    public static final String ATTR_USER_ROLES = "X-User-Roles";
    /** 鉴权后写入的请求属性：角色可访问等级集合（逗号分隔，如 L3,L4） */
    public static final String ATTR_DOC_LEVELS = "X-Doc-Levels";
    /** 鉴权后写入的请求属性：兼容字段，可访问等级中的最高等级（如 L3） */
    public static final String ATTR_DOC_CLEARANCE = "X-Doc-Clearance";

    private GatewayHeaders() {
    }

    /** 解析 X-Role-Id：缺失或非法返回 null（由权限服务按合并全部角色处理） */
    public static Long parseRoleId(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(header.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
