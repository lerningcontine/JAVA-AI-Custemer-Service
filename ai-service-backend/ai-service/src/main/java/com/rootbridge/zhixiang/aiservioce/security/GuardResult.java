package com.rootbridge.zhixiang.aiservioce.security;

import java.util.Map;

/**
 * 鉴权守卫结果：allowed=false 时 status / message 描述拒绝原因；
 * allowed=true 时 attributes 为需要写入 HttpServletRequest 的身份与权限属性。
 */
public record GuardResult(boolean allowed, int status, String message, Map<String, Object> attributes) {

    public static GuardResult allow(Map<String, Object> attributes) {
        return new GuardResult(true, 200, null, attributes == null ? Map.of() : attributes);
    }

    public static GuardResult deny(int status, String message) {
        return new GuardResult(false, status, message, Map.of());
    }
}
