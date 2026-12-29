package com.rootbridge.zhixiang.documenttool.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.documenttool.config.DocumentToolProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 内部工具管理员守卫：
 * 1) 依赖网关完成 JWT 签名 + Redis 会话校验并注入 X-User-Id；
 * 2) 本过滤器再向 user-permissions 查询实时角色，仅允许 ROLE_ADMIN / ROLE_MANAGER 访问。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 200)
@RequiredArgsConstructor
public class AdminRoleFilter extends OncePerRequestFilter {

    private final AuthzClient authzClient;
    private final DocumentToolProperties properties;
    private final ObjectMapper objectMapper;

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
                    "未登录或缺少网关身份头，请通过网关访问内部工具");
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
            List<String> roles = authzClient.getRoles(userId);
            List<String> allowed = properties.getAuth().getAllowedRoles();
            boolean permitted = roles.stream().anyMatch(allowed::contains);
            if (!permitted) {
                writeJson(response, HttpStatus.FORBIDDEN, 403,
                        "无访问权限：内部工具仅对超级管理员和管理员开放");
                return;
            }
            request.setAttribute("X-User-Roles", String.join(",", roles));
            chain.doFilter(request, response);
        } catch (AuthzClient.AuthzUnavailableException e) {
            writeJson(response, HttpStatus.SERVICE_UNAVAILABLE, 503, e.getMessage());
        }
    }

    private void writeJson(HttpServletResponse response, HttpStatus status, int code, String msg) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(Map.of("code", code, "msg", msg)));
    }

    /** 确保在 Spring Security / MVC 之前执行 */
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 200;
    }
}
