package com.rootbridge.zhixiang.userpermissions.controller;

import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.service.AuthzService;
import com.rootbridge.zhixiang.userpermissions.service.RoleManageService;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 角色管理接口（用户管理 → 角色管理）：角色新增 / 编辑 / 删除、权限树查询、文档访问密级，
 * 以及「系统设置 → 默认创建账户的角色」。
 * <p>
 * 权限：菜单「角色管理」需 role:list；新增/编辑/删除分别需 role:add / role:edit / role:delete
 * （超级管理员默认拥有全部权限，管理员角色默认绑定 role:list/add/edit/delete）；默认角色设置需 system-settings:view。
 */
@RestController
@RequestMapping("/system_front")
public class RoleManageController {

    private final AuthzService authzService;
    private final RoleManageService roleManageService;

    public RoleManageController(AuthzService authzService, RoleManageService roleManageService) {
        this.authzService = authzService;
        this.roleManageService = roleManageService;
    }

    /** 权限树：用于角色管理页勾选菜单/按钮权限（含角色专属标记 exclusiveRoles） */
    @GetMapping("/permissions")
    public ReturnInformation permissions(@RequestHeader("X-User-Id") Long operatorId,
                                         @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "role:list");
        return ReturnInformation.of(200, roleManageService.permissionTree(), "ok");
    }

    /** 新增角色（自定义角色）：编码需 ROLE_ 前缀且唯一；可同时指定菜单权限与文档访问密级 */
    @PostMapping("/roles")
    public ReturnInformation create(@RequestHeader("X-User-Id") Long operatorId,
                                    @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader,
                                    @RequestBody Map<String, Object> body) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "role:add");
        return ReturnInformation.of(200, roleManageService.createRole(body), "角色创建成功");
    }

    /** 编辑角色：名称、描述、数据范围、状态、文档访问密级、菜单权限；内置角色不可改编码/不可停用，超管角色不可修改 */
    @PutMapping("/roles/{id}")
    public ReturnInformation update(@RequestHeader("X-User-Id") Long operatorId,
                                    @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader,
                                    @PathVariable Long id,
                                    @RequestBody Map<String, Object> body) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "role:edit");
        return ReturnInformation.of(200, roleManageService.updateRole(id, body), "角色已保存");
    }

    /** 删除角色：仅可删除无用户绑定的自定义角色，内置角色与默认角色不可删除 */
    @DeleteMapping("/roles/{id}")
    public ReturnInformation delete(@RequestHeader("X-User-Id") Long operatorId,
                                    @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader,
                                    @PathVariable Long id) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "role:delete");
        roleManageService.deleteRole(id);
        return ReturnInformation.of(200, null, "角色已删除");
    }

    /** 读取默认创建账户的角色（系统设置） */
    @GetMapping("/settings/default-role")
    public ReturnInformation defaultRole(@RequestHeader("X-User-Id") Long operatorId,
                                         @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "system-settings:view");
        return ReturnInformation.of(200, roleManageService.getDefaultRoleSetting(), "ok");
    }

    /** 修改默认创建账户的角色：新注册用户与管理员新增未指定角色的用户将绑定该角色 */
    @PutMapping("/settings/default-role")
    public ReturnInformation updateDefaultRole(@RequestHeader("X-User-Id") Long operatorId,
                                               @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader,
                                               @RequestBody Map<String, Object> body) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "system-settings:view");
        Long roleId = parseLong(body == null ? null : body.get("roleId"));
        return ReturnInformation.of(200, roleManageService.updateDefaultRole(roleId), "默认角色已保存");
    }

    private Long parseLong(Object raw) {
        if (raw == null || String.valueOf(raw).isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("角色 ID 不合法");
        }
    }

    private Long parseRoleId(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(header.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
