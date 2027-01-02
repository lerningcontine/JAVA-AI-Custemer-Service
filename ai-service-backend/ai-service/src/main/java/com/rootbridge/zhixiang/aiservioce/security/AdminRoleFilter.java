package com.rootbridge.zhixiang.aiservioce.security;

import com.fasterxml.jackson.databind.ObjectMapper;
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

/**
 * 统一入口守卫（策略链调度器）：
 * <ol>
 *   <li>校验网关注入的 X-User-Id（缺失 / 非法返回 401）；</li>
 *   <li>按顺序选择第一个 supports(uri) 的 {@link RequestGuard}（聊天 / 会话统计 / 内部工具兜底）执行鉴权；</li>
 *   <li>拒绝时输出统一 JSON；放行时把守卫解析出的角色与文档等级属性写入请求供后续使用。</li>
 * </ol>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 200)
public class AdminRoleFilter extends OncePerRequestFilter {

    private final List<RequestGuard> guards;
    private final ObjectMapper objectMapper;

    public AdminRoleFilter(List<RequestGuard> guards, ObjectMapper objectMapper) {
        this.guards = guards;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        Long userId = parseUserId(request);
        if (userId == null) {
            String raw = request.getHeader(GatewayHeaders.USER_ID);
            writeJson(response, HttpStatus.UNAUTHORIZED, 401,
                    raw == null || raw.isBlank() ? "未登录或缺少网关身份头，请通过网关访问" : "无效的用户身份");
            return;
        }
        RequestGuard guard = resolveGuard(request.getRequestURI());
        try {
            GuardResult result = guard.authorize(request, userId);
            if (!result.allowed()) {
                writeJson(response, HttpStatus.valueOf(result.status()), result.status(), result.message());
                return;
            }
            result.attributes().forEach(request::setAttribute);
            chain.doFilter(request, response);
        } catch (AuthzClient.AuthzUnavailableException e) {
            writeJson(response, HttpStatus.SERVICE_UNAVAILABLE, 503, e.getMessage());
        }
    }

    private RequestGuard resolveGuard(String uri) {
        for (RequestGuard guard : guards) {
            if (guard.supports(uri)) {
                return guard;
            }
        }
        // 兜底：AdminToolGuard 始终 supports，不会走到这里；若被误移除则拒绝访问
        return new RejectAllGuard();
    }

    private static Long parseUserId(HttpServletRequest request) {
        String header = request.getHeader(GatewayHeaders.USER_ID);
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

    /** 没有匹配守卫时的兜底：拒绝所有请求（fail closed） */
    private static final class RejectAllGuard implements RequestGuard {
        @Override
        public boolean supports(String uri) {
            return true;
        }

        @Override
        public GuardResult authorize(HttpServletRequest request, Long userId) {
            return GuardResult.deny(403, "无访问权限");
        }
    }
}
