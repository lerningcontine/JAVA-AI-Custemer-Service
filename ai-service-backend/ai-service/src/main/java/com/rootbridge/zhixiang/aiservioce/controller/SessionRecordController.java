package com.rootbridge.zhixiang.aiservioce.controller;

import com.rootbridge.zhixiang.aiservioce.common.ApiResponse;
import com.rootbridge.zhixiang.aiservioce.service.SessionRecordService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 会话记录（跨 AI 智能客服与人工客服的统一只读视图，经网关 /user-serv/ai-serv/api/session-records/**）。
 * 访问控制：由 AdminRoleFilter 校验当前所选角色拥有权限码 {@code sessions:view}。
 */
@RestController
@RequestMapping("/api/session-records")
public class SessionRecordController {

    private final SessionRecordService service;

    public SessionRecordController(SessionRecordService service) {
        this.service = service;
    }

    /** 分页查询：keyword / type(AI|HUMAN) / status / startDate / endDate / page / size */
    @GetMapping
    public ApiResponse<Map<String, Object>> list(@RequestParam(required = false) String keyword,
                                                 @RequestParam(required = false) String type,
                                                 @RequestParam(required = false) String status,
                                                 @RequestParam(required = false) String startDate,
                                                 @RequestParam(required = false) String endDate,
                                                 @RequestParam(required = false) String page,
                                                 @RequestParam(required = false) String size) {
        return ApiResponse.ok(service.list(keyword, type, status, startDate, endDate, page, size));
    }

    /** 会话详情（含完整对话消息） */
    @GetMapping("/{type}/{sessionId}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable String type, @PathVariable String sessionId) {
        Map<String, Object> detail = service.detail(type, sessionId);
        if (detail == null) {
            return ApiResponse.fail(404, "会话记录不存在或已被删除");
        }
        return ApiResponse.ok(detail);
    }
}
