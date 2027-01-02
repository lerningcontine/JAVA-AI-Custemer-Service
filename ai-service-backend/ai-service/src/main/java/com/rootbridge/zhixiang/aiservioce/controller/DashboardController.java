package com.rootbridge.zhixiang.aiservioce.controller;

import com.rootbridge.zhixiang.aiservioce.common.ApiResponse;
import com.rootbridge.zhixiang.aiservioce.service.DashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 工作台运营统计（真实会话数据，经网关 /user-serv/ai-serv/api/dashboard/**）。
 * 访问控制：由 AdminRoleFilter 校验当前所选角色拥有权限码 {@code sessions:view}。
 */
@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final DashboardService service;

    public DashboardController(DashboardService service) {
        this.service = service;
    }

    /** 今日四项指标 + 最近 7 天 AI / 人工会话趋势 */
    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        return ApiResponse.ok(service.overview());
    }
}
