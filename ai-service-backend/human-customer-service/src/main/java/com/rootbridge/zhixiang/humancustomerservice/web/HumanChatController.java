package com.rootbridge.zhixiang.humancustomerservice.web;

import com.rootbridge.zhixiang.humancustomerservice.config.HumanProperties;
import com.rootbridge.zhixiang.humancustomerservice.security.AuthzClient;
import com.rootbridge.zhixiang.humancustomerservice.ws.HumanChatHub;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 人工客服 REST 接口（经网关 /user-serv/human-serv/** 转发到本服务 8030）。
 * <ul>
 *   <li>工作台（仅人工客服/管理员/客服/经理角色）：概览、会话列表、会话消息、结束会话</li>
 *   <li>客户侧：当前人工会话与消息查询</li>
 * </ul>
 * 实时通信走 Netty WebSocket（8031 端口 /ws?token=访问令牌）。
 */
@RestController
public class HumanChatController {

    private final HumanChatHub hub;
    private final AuthzClient authzClient;
    private final HumanProperties props;

    public HumanChatController(HumanChatHub hub, AuthzClient authzClient, HumanProperties props) {
        this.hub = hub;
        this.authzClient = authzClient;
        this.props = props;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", "UP");
        data.put("service", "human-customer-service");
        data.put("wsPort", props.getNetty().getPort());
        data.put("wsPath", props.getNetty().getPath());
        return data;
    }

    // ==================== 工作台（人工客服） ====================

    @GetMapping("/api/agent/overview")
    public ApiResponse<Map<String, Object>> overview(HttpServletRequest request) {
        long uid = requireAgent(request);
        return ApiResponse.ok(hub.overview(uid));
    }

    @GetMapping("/api/agent/sessions")
    public ApiResponse<Map<String, Object>> sessions(HttpServletRequest request) {
        long uid = requireAgent(request);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessions", hub.sessionsForAgent(uid));
        data.put("overview", hub.overview(uid));
        return ApiResponse.ok(data);
    }

    @GetMapping("/api/agent/sessions/{sessionId}/messages")
    public ApiResponse<Map<String, Object>> agentMessages(@PathVariable String sessionId, HttpServletRequest request) {
        long uid = requireAgent(request);
        boolean admin = authzClient.isAdmin(uid, roleIdOf(request));
        return ApiResponse.ok(hub.sessionDetailForAgent(uid, sessionId, admin));
    }

    @PostMapping("/api/agent/sessions/{sessionId}/close")
    public ApiResponse<Map<String, Object>> closeSession(@PathVariable String sessionId, HttpServletRequest request) {
        long uid = requireAgent(request);
        boolean ok = hub.closeByAgent(uid, sessionId);
        if (!ok) {
            throw new IllegalArgumentException("会话不存在、已结束或不属于当前客服");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", sessionId);
        data.put("closed", true);
        return ApiResponse.ok(data);
    }

    // ==================== 客户侧 ====================

    @GetMapping("/api/human/current")
    public ApiResponse<Map<String, Object>> current(HttpServletRequest request) {
        long uid = requireUser(request);
        return ApiResponse.ok(hub.currentForUser(uid));
    }

    @GetMapping("/api/human/sessions/{sessionId}/messages")
    public ApiResponse<Map<String, Object>> humanMessages(@PathVariable String sessionId, HttpServletRequest request) {
        long uid = requireUser(request);
        return ApiResponse.ok(hub.messagesForUser(uid, sessionId));
    }

    // ==================== 鉴权 ====================

    private long requireUser(HttpServletRequest request) {
        String id = request.getHeader("X-User-Id");
        if (id == null || id.isBlank()) {
            throw new ApiException(401, "未登录或缺少用户身份");
        }
        try {
            return Long.parseLong(id.trim());
        } catch (NumberFormatException e) {
            throw new ApiException(401, "无效的用户身份");
        }
    }

    private long requireAgent(HttpServletRequest request) {
        long uid = requireUser(request);
        // 按网关解析的当前进入角色（X-Role-Id）判断客服身份；旧 token 无该头时兼容按全部角色判断
        List<String> roles = authzClient.getRoles(uid, roleIdOf(request));
        boolean allowed = roles.stream().anyMatch(props.getAgentRoles()::contains);
        if (!allowed) {
            throw new ApiException(403, "无访问权限：人工客服工作台仅对人工客服角色开放");
        }
        return uid;
    }

    private Long roleIdOf(HttpServletRequest request) {
        String raw = request.getHeader("X-Role-Id");
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
