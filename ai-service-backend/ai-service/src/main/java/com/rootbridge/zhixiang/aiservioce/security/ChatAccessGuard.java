package com.rootbridge.zhixiang.aiservioce.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 智能客服路径（/api/chat/**）守卫：
 * 按当前所选角色（X-Role-Id，缺省合并全部角色）校验 ai-chat:view 权限，并解析角色可访问的文档等级集合。
 * 人工客服账号（ROLE_HUMAN_AGENT）只负责人工工作台，不作为 AI 提问入口；
 * 权限服务不可用时按 X-Role-Code 兜底（仍拒绝人工客服角色），文档等级按 L4 保守兜底。
 */
@Component
@Order(10)
public class ChatAccessGuard implements RequestGuard {

    private static final String DEFAULT_LEVEL = "L4";
    private static final String ROLE_HUMAN_AGENT = "ROLE_HUMAN_AGENT";

    private final AuthzClient authzClient;

    public ChatAccessGuard(AuthzClient authzClient) {
        this.authzClient = authzClient;
    }

    @Override
    public boolean supports(String uri) {
        return uri != null && (uri.equals("/api/chat") || uri.startsWith("/api/chat/"));
    }

    @Override
    public GuardResult authorize(HttpServletRequest request, Long userId) {
        Long roleId = GatewayHeaders.parseRoleId(request.getHeader(GatewayHeaders.ROLE_ID));
        String roleCode = request.getHeader(GatewayHeaders.ROLE_CODE);
        boolean canAskAi;
        String roles = "";
        String docLevel = DEFAULT_LEVEL;
        String docLevels = DEFAULT_LEVEL;
        try {
            AuthzClient.UserAuth auth = authzClient.getUserAuth(userId, roleId);
            canAskAi = auth.hasPermission("ai-chat:view");
            roles = String.join(",", auth.roles());
            if (auth.docLevel() != null && !auth.docLevel().isBlank()) {
                docLevel = auth.docLevel();
            }
            if (auth.docLevels() != null && !auth.docLevels().isEmpty()) {
                docLevels = String.join(",", auth.docLevels());
                docLevel = auth.docLevels().get(0);
            } else if (auth.docLevel() != null && !auth.docLevel().isBlank()) {
                docLevels = docLevel;
            }
        } catch (AuthzClient.AuthzUnavailableException ignore) {
            canAskAi = !ROLE_HUMAN_AGENT.equals(roleCode);
            if (roleCode != null && !roleCode.isBlank()) {
                roles = roleCode;
            }
        }
        if (!canAskAi) {
            return GuardResult.deny(403, "当前角色无权使用 AI 智能客服（人工客服账号请前往「人工客服工作台」接待客户）");
        }
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put(GatewayHeaders.ATTR_USER_ROLES, roles);
        attrs.put(GatewayHeaders.ATTR_DOC_CLEARANCE, docLevel);
        attrs.put(GatewayHeaders.ATTR_DOC_LEVELS, docLevels);
        return GuardResult.allow(attrs);
    }
}
