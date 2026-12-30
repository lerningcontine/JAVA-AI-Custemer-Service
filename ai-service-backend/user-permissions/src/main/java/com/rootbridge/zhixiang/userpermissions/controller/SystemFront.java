package com.rootbridge.zhixiang.userpermissions.controller;


import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.service.MenuService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/system_front")
public class SystemFront {

    @Autowired
    private MenuService menuService;

    @GetMapping("/dashboard")
    public ReturnInformation dashboard() {

        return null;
    }

    /** 动态菜单：由网关注入 X-User-Id 与所选角色 X-Role-Id，按 RBAC 五表返回菜单树 + 权限码 + 当前角色 */
    @GetMapping("/menus")
    public ReturnInformation menus(@RequestHeader("X-User-Id") Long userId,
                                   @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader) {
        return ReturnInformation.of(200, menuService.getUserMenus(userId, parseRoleId(roleIdHeader)), "ok");
    }

    private Long parseRoleId(String raw) {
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
