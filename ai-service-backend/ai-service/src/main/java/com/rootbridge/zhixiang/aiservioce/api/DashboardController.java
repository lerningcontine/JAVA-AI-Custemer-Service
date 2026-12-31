package com.rootbridge.zhixiang.aiservioce.api;

import com.rootbridge.zhixiang.aiservioce.service.DashboardStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 工作台运营统计（真实会话数据，经网关 /user-serv/ai-serv/api/dashboard/**）。
 * <ul>
 *   <li>{@code GET /api/dashboard/overview} 今日四项指标 + 最近 7 天 AI / 人工会话趋势</li>
 * </ul>
 * 访问控制：由 AdminRoleFilter 校验当前所选角色拥有权限码 {@code sessions:view}
 * （超级管理员、管理员、客服默认拥有；普通用户与人工客服角色无权限，返回 403）。
 */
@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final DashboardStore store;

    public DashboardController(DashboardStore store) {
        this.store = store;
    }

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        return ApiResponse.ok(store.overview());
    }
}
