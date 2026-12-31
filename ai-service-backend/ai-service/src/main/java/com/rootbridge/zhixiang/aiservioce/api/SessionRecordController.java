package com.rootbridge.zhixiang.aiservioce.api;

import com.rootbridge.zhixiang.aiservioce.service.SessionRecordStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * 会话记录（跨 AI 智能客服与人工客服的统一只读视图，经网关 /user-serv/ai-serv/api/session-records/**）。
 * <ul>
 *   <li>{@code GET /api/session-records}                       分页查询：keyword / type(AI|HUMAN) / status(OPEN|ENDED|WAITING|ACTIVE|DONE|CLOSED) / startDate / endDate / page / size</li>
 *   <li>{@code GET /api/session-records/{type}/{sessionId}}    会话详情（含完整对话消息）</li>
 * </ul>
 * 访问控制：由 AdminRoleFilter 校验当前所选角色拥有权限码 {@code sessions:view}
 * （超级管理员、管理员、客服默认拥有；普通用户与人工客服角色无权限，返回 403）。
 */
@RestController
@RequestMapping("/api/session-records")
public class SessionRecordController {

    private final SessionRecordStore store;

    public SessionRecordController(SessionRecordStore store) {
        this.store = store;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> list(@RequestParam(required = false) String keyword,
                                                 @RequestParam(required = false) String type,
                                                 @RequestParam(required = false) String status,
                                                 @RequestParam(required = false) String startDate,
                                                 @RequestParam(required = false) String endDate,
                                                 @RequestParam(required = false) String page,
                                                 @RequestParam(required = false) String size) {
        Map<String, String> params = new HashMap<>();
        params.put("keyword", keyword);
        params.put("type", type);
        params.put("status", status);
        params.put("startDate", startDate);
        params.put("endDate", endDate);
        params.put("page", page);
        params.put("size", size);
        return ApiResponse.ok(store.list(params));
    }

    @GetMapping("/{type}/{sessionId}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable String type, @PathVariable String sessionId) {
        Map<String, Object> detail = store.detail(type, sessionId);
        if (detail == null) {
            return ApiResponse.fail(404, "会话记录不存在或已被删除");
        }
        return ApiResponse.ok(detail);
    }
}
