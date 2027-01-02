package com.rootbridge.zhixiang.aiservioce.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 会话记录 / 工作台运营统计路径守卫：基于跨 AI 与人工客服会话数据，
 * 校验当前所选角色的 sessions:view 权限（超级管理员 / 管理员 / 客服默认拥有）。
 */
@Component
@Order(20)
public class SessionViewGuard implements RequestGuard {

    private final AuthzClient authzClient;

    public SessionViewGuard(AuthzClient authzClient) {
        this.authzClient = authzClient;
    }

    @Override
    public boolean supports(String uri) {
        return isSessionRecordPath(uri) || isDashboardPath(uri);
    }

    @Override
    public GuardResult authorize(HttpServletRequest request, Long userId) {
        Long roleId = GatewayHeaders.parseRoleId(request.getHeader(GatewayHeaders.ROLE_ID));
        boolean canView = authzClient.getUserAuth(userId, roleId).hasPermission("sessions:view");
        if (!canView) {
            String msg = isSessionRecordPath(request.getRequestURI())
                    ? "无访问权限：当前角色无权查看会话记录"
                    : "无访问权限：当前角色无权查看工作台统计";
            return GuardResult.deny(403, msg);
        }
        return GuardResult.allow(java.util.Map.of());
    }

    private static boolean isSessionRecordPath(String uri) {
        return uri != null && (uri.equals("/api/session-records") || uri.startsWith("/api/session-records/"));
    }

    private static boolean isDashboardPath(String uri) {
        return uri != null && (uri.equals("/api/dashboard") || uri.startsWith("/api/dashboard/"));
    }
}
