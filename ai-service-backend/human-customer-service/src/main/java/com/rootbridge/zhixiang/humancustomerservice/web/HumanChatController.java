package com.rootbridge.zhixiang.humancustomerservice.web;

import com.rootbridge.zhixiang.humancustomerservice.config.HumanProperties;
import com.rootbridge.zhixiang.humancustomerservice.security.AuthzClient;
import com.rootbridge.zhixiang.humancustomerservice.ws.HumanChatHub;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 人工客服 REST 接口（经网关 /user-serv/human-serv/** 转发到本服务 8030）。
 * <ul>
 *   <li>工作台（仅人工客服角色）：概览、会话列表、会话消息、结束会话</li>
 *   <li>系统设置（仅超级管理员）：人工客服接待上限查询与修改</li>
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
        // 工作台仅对人工客服角色开放（超管需切换到「人工客服」角色进入）；
        // 进入后是否可查看其他客服的会话，按账号是否拥有 ROLE_ADMIN（不限于当前所选角色）判断
        boolean admin = authzClient.isAdmin(uid);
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

    // ==================== 系统设置（仅超级管理员；按当前所选角色须为 ROLE_ADMIN） ====================

    /** 查询人工客服接待上限（每名客服最多同时接待客户数） */
    @GetMapping("/api/admin/settings/capacity")
    public ApiResponse<Map<String, Object>> capacitySetting(HttpServletRequest request) {
        requireAdmin(request);
        return ApiResponse.ok(capacitySettingData());
    }

    /** 修改人工客服接待上限：持久化到 human_setting 并立即热生效（在线客服实时收到新 capacity，排队客户会被重新分配） */
    @PutMapping("/api/admin/settings/capacity")
    public ApiResponse<Map<String, Object>> updateCapacitySetting(@RequestBody(required = false) Map<String, Object> body,
                                                                  HttpServletRequest request) {
        long uid = requireAdmin(request);
        Object raw = body == null ? null : body.get("capacity");
        if (raw == null) {
            throw new ApiException(400, "缺少 capacity 参数");
        }
        long requested;
        if (raw instanceof Number n) {
            double d = n.doubleValue();
            if (Double.isNaN(d) || d != Math.rint(d)) {
                throw new ApiException(400, "接待上限必须为整数");
            }
            requested = (long) d;
        } else {
            try {
                requested = Long.parseLong(String.valueOf(raw).trim());
            } catch (NumberFormatException e) {
                throw new ApiException(400, "接待上限必须为整数");
            }
        }
        if (requested < HumanChatHub.MIN_AGENT_CAPACITY || requested > HumanChatHub.MAX_AGENT_CAPACITY) {
            throw new ApiException(400, "每名客服最多同时接待客户数需在 "
                    + HumanChatHub.MIN_AGENT_CAPACITY + "~" + HumanChatHub.MAX_AGENT_CAPACITY + " 之间");
        }
        int saved = hub.updateAgentCapacity((int) requested, uid);
        Map<String, Object> data = capacitySettingData();
        data.put("saved", saved);
        return ApiResponse.ok(data);
    }

    private Map<String, Object> capacitySettingData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("capacity", hub.getAgentCapacity());
        data.put("min", HumanChatHub.MIN_AGENT_CAPACITY);
        data.put("max", HumanChatHub.MAX_AGENT_CAPACITY);
        data.put("defaultCapacity", props.getAgentCapacity());
        return data;
    }

    private long requireAdmin(HttpServletRequest request) {
        long uid = requireUser(request);
        if (!authzClient.isAdmin(uid, roleIdOf(request))) {
            throw new ApiException(403, "无访问权限：仅超级管理员可修改人工客服接待上限");
        }
        return uid;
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
