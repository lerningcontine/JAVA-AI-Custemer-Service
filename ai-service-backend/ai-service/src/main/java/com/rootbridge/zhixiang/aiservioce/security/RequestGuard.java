package com.rootbridge.zhixiang.aiservioce.security;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 鉴权守卫策略（Strategy）：按请求路径匹配一类资源，返回放行（附带写入请求的属性）或拒绝结果。
 * {@link AdminRoleFilter} 作为策略链的调度者，不再用 if/else 按 URI 硬编码分支。
 */
public interface RequestGuard {

    /** 是否负责该请求路径 */
    boolean supports(String uri);

    /**
     * 执行鉴权并返回结果；权限服务不可用时抛出 {@link AuthzClient.AuthzUnavailableException}，
     * 由过滤器统一转为 503。
     */
    GuardResult authorize(HttpServletRequest request, Long userId);
}
