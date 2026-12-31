package com.rootbridge.zhixiang.aiservioce.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 内部工具管理员守卫：依赖网关注入 X-User-Id，再实时核验 ROLE_ADMIN / ROLE_MANAGER */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 200)
public class AdminRoleFilter extends OncePerRequestFilter {

    private final AuthzClient authzClient;
    private final RagProperties properties;
    private final ObjectMapper objectMapper;

    public AdminRoleFilter(AuthzClient authzClient, RagProperties properties, ObjectMapper objectMapper) {
        this.authzClient = authzClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        String userIdHeader = request.getHeader("X-User-Id");
        if (userIdHeader == null || userIdHeader.isBlank()) {
            writeJson(response, HttpStatus.UNAUTHORIZED, 401,
                    "未登录或缺少网关身份头，请通过网关访问");
            return;
        }
        Long userId;
        try {
            userId = Long.parseLong(userIdHeader.trim());
        } catch (NumberFormatException e) {
            writeJson(response, HttpStatus.UNAUTHORIZED, 401, "无效的用户身份");
            return;
        }
        try {
            // AI 智能客服：按当前所选角色（X-Role-Id，缺省合并全部角色）校验 ai-chat:view 权限。
            // 人工客服账号（ROLE_HUMAN_AGENT）只负责在「人工客服工作台」接待客户，不作为 AI 提问入口；
            // 所选角色同时用于收敛可检索密级（取角色管理配置的文档访问密级 docLevel，缺省 L4）。
            if (isChatPath(request.getRequestURI())) {
                Long roleId = parseRoleId(request.getHeader("X-Role-Id"));
                String roleCode = request.getHeader("X-Role-Code");
                boolean canAskAi;
                String roles = "";
                // 当前所选角色可访问文档等级集合（角色管理勾选，如 L3,L4）；兼容字段 docLevel 为其中最高等级。
                // 权限服务不可用时按 L4 兜底（仅公开资料）
                String docLevel = "L4";
                String docLevels = "L4";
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
                    // 权限服务不可用时保持可用性：按 token 中的角色编码兜底（人工客服角色仍拒绝）
                    canAskAi = !"ROLE_HUMAN_AGENT".equals(roleCode);
                    if (roleCode != null && !roleCode.isBlank()) {
                        roles = roleCode;
                    }
                }
                if (!canAskAi) {
                    writeJson(response, HttpStatus.FORBIDDEN, 403,
                            "当前角色无权使用 AI 智能客服（人工客服账号请前往「人工客服工作台」接待客户）");
                    return;
                }
                request.setAttribute("X-User-Roles", roles);
                request.setAttribute("X-Doc-Clearance", docLevel);
                request.setAttribute("X-Doc-Levels", docLevels);
                chain.doFilter(request, response);
                return;
            }
            // 会话记录 / 工作台运营统计：基于跨 AI 与人工客服会话数据，按当前所选角色的 sessions:view 权限校验
            // （超级管理员 / 管理员 / 客服默认拥有；普通用户、人工客服角色无权限）
            if (isSessionRecordPath(request.getRequestURI()) || isDashboardPath(request.getRequestURI())) {
                Long roleId = parseRoleId(request.getHeader("X-Role-Id"));
                boolean canView;
                try {
                    canView = authzClient.getUserAuth(userId, roleId).hasPermission("sessions:view");
                } catch (AuthzClient.AuthzUnavailableException e) {
                    writeJson(response, HttpStatus.SERVICE_UNAVAILABLE, 503, e.getMessage());
                    return;
                }
                if (!canView) {
                    String msg = isSessionRecordPath(request.getRequestURI())
                            ? "无访问权限：当前角色无权查看会话记录"
                            : "无访问权限：当前角色无权查看工作台统计";
                    writeJson(response, HttpStatus.FORBIDDEN, 403, msg);
                    return;
                }
                chain.doFilter(request, response);
                return;
            }
            List<String> roles = authzClient.getRoles(userId);
            boolean permitted = roles.stream().anyMatch(properties.getAllowedRoles()::contains);
            if (!permitted) {
                writeJson(response, HttpStatus.FORBIDDEN, 403,
                        "无访问权限：向量知识库仅对超级管理员和管理员开放");
                return;
            }
            request.setAttribute("X-User-Roles", String.join(",", roles));
            chain.doFilter(request, response);
        } catch (AuthzClient.AuthzUnavailableException e) {
            writeJson(response, HttpStatus.SERVICE_UNAVAILABLE, 503, e.getMessage());
        }
    }

    private static boolean isChatPath(String uri) {
        return uri != null && (uri.equals("/api/chat") || uri.startsWith("/api/chat/"));
    }

    private static boolean isSessionRecordPath(String uri) {
        return uri != null && (uri.equals("/api/session-records") || uri.startsWith("/api/session-records/"));
    }

    private static boolean isDashboardPath(String uri) {
        return uri != null && (uri.equals("/api/dashboard") || uri.startsWith("/api/dashboard/"));
    }

    private static Long parseRoleId(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(header.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void writeJson(HttpServletResponse response, HttpStatus status, int code, String msg) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("msg", msg);
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

}
