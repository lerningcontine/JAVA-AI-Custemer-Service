package com.rootbridge.zhixiang.aiservioce.security;

import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 内部工具 / 知识库管理路径的默认守卫（兜底策略）：要求用户任一角色属于 rag.allowed-roles
 * （默认 ROLE_ADMIN / ROLE_MANAGER），并写入 X-User-Roles 供后续使用。
 */
@Component
@Order(100)
public class AdminToolGuard implements RequestGuard {

    private final AuthzClient authzClient;
    private final RagProperties properties;

    public AdminToolGuard(AuthzClient authzClient, RagProperties properties) {
        this.authzClient = authzClient;
        this.properties = properties;
    }

    /** 兜底策略：匹配其余所有路径 */
    @Override
    public boolean supports(String uri) {
        return true;
    }

    @Override
    public GuardResult authorize(HttpServletRequest request, Long userId) {
        List<String> roles = authzClient.getRoles(userId);
        boolean permitted = roles.stream().anyMatch(properties.getAllowedRoles()::contains);
        if (!permitted) {
            return GuardResult.deny(403, "无访问权限：向量知识库仅对超级管理员和管理员开放");
        }
        return GuardResult.allow(Map.of(GatewayHeaders.ATTR_USER_ROLES, String.join(",", roles)));
    }
}
