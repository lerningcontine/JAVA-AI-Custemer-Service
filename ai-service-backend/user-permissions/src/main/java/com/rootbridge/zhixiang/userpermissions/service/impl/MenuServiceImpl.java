package com.rootbridge.zhixiang.userpermissions.service.impl;

import com.rootbridge.zhixiang.userpermissions.entity.MenuVO;
import com.rootbridge.zhixiang.userpermissions.entity.RoleVO;
import com.rootbridge.zhixiang.userpermissions.entity.SysPermission;
import com.rootbridge.zhixiang.userpermissions.entity.SysRole;
import com.rootbridge.zhixiang.userpermissions.entity.UserMenuVO;
import com.rootbridge.zhixiang.userpermissions.exception.AccessDeniedException;
import com.rootbridge.zhixiang.userpermissions.mapper.SysPermissionMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysRoleMapper;
import com.rootbridge.zhixiang.userpermissions.service.MenuService;
import com.rootbridge.zhixiang.userpermissions.service.RoleManageService;
import com.rootbridge.zhixiang.userpermissions.support.RoleExclusivePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class MenuServiceImpl implements MenuService {

    @Autowired
    private SysPermissionMapper permissionMapper;

    @Autowired
    private SysRoleMapper roleMapper;

    @Autowired
    private RoleManageService roleManageService;

    @Override
    public UserMenuVO getUserMenus(Long userId) {
        return getUserMenus(userId, null);
    }

    @Override
    public UserMenuVO getUserMenus(Long userId, Long roleId) {
        UserMenuVO result = new UserMenuVO();
        if (userId == null) {
            return result;
        }

        List<SysPermission> perms;
        List<String> roleCodes;
        if (roleId == null) {
            // 兼容未携带角色的旧 token：合并该用户全部角色；超级管理员默认拥有全部权限
            roleCodes = roleMapper.selectRoleCodesByUserId(userId);
            perms = roleCodes.contains("ROLE_ADMIN")
                    ? RoleExclusivePermissions.filterForAdmin(permissionMapper.selectAllActive())
                    : permissionMapper.selectByUserId(userId);
            List<String> levels = roleManageService.maxDocLevelsForUser(userId);
            result.setDocLevels(levels);
            result.setDocLevel(levels.isEmpty() ? "L4" : levels.get(0));
        } else {
            SysRole role = resolveSelectedRole(userId, roleId);
            if (role == null) {
                throw new AccessDeniedException("当前所选角色无效或已停用，请重新登录");
            }
            roleCodes = List.of(role.getRoleCode());
            perms = "ROLE_ADMIN".equals(role.getRoleCode())
                    ? RoleExclusivePermissions.filterForAdmin(permissionMapper.selectAllActive())
                    : permissionMapper.selectByRoleId(roleId);
            result.setCurrentRole(RoleVO.of(role));
            // 所选角色的可访问文档等级集合：由角色管理勾选（超管固定 L1~L4 全部），ai-service 据此过滤检索结果
            List<String> levels = roleManageService.docLevelsOf(role);
            result.setDocLevels(levels);
            result.setDocLevel(roleManageService.docLevelOf(role));
        }
        result.setRoles(roleCodes);

        List<SysPermission> menuPerms = new ArrayList<>();
        for (SysPermission p : perms) {
            if (p.getPermCode() != null && !p.getPermCode().isEmpty()) {
                result.getPermissions().add(p.getPermCode());
            }
            // 仅 M 类型且 visible != 0 的项参与菜单树构建
            if ("M".equals(p.getType()) && !Byte.valueOf((byte) 0).equals(p.getVisible())) {
                menuPerms.add(p);
            }
        }

        List<MenuVO> roots = new ArrayList<>();
        Map<Long, MenuVO> groupMap = new HashMap<>();
        Set<Long> rootGroupIds = new HashSet<>();
        List<MenuVO> orphans = new ArrayList<>();

        // 预置全部分组容器：用户只拥有某分组下部分菜单时，父分组可能不在其权限列表里
        for (SysPermission g : permissionMapper.selectVisibleGroups()) {
            groupMap.put(g.getId(), toMenuVO(g));
        }

        // 第一遍：用户显式拥有的分组按顺序加入 roots
        for (SysPermission p : menuPerms) {
            Long parentId = p.getParentId();
            if (parentId == null || parentId == 0L) {
                MenuVO group = toMenuVO(p);
                groupMap.put(p.getId(), group);
                if (rootGroupIds.add(p.getId())) {
                    roots.add(group);
                }
            }
        }

        // 第二遍：把二级页面挂到对应分组；预置父分组按需加入 roots
        for (SysPermission p : menuPerms) {
            Long parentId = p.getParentId();
            if (parentId == null || parentId == 0L) {
                continue;
            }
            MenuVO vo = toMenuVO(p);
            MenuVO parent = groupMap.get(parentId);
            if (parent != null) {
                parent.getChildren().add(vo);
                if (rootGroupIds.add(parentId)) {
                    roots.add(parent);
                }
            } else {
                orphans.add(vo);
            }
        }
        roots.addAll(orphans);
        result.setMenus(roots);
        return result;
    }

    private MenuVO toMenuVO(SysPermission p) {
        MenuVO vo = new MenuVO();
        vo.setId(p.getId());
        vo.setParentId(p.getParentId());
        vo.setPath(p.getPath());
        vo.setComponent(p.getComponent());
        vo.setTitle(p.getPermName());
        vo.setIcon(p.getIcon());
        vo.setPermCode(p.getPermCode());
        vo.setSortOrder(p.getSortOrder());
        return vo;
    }

    /** 选定的角色必须存在、启用且属于当前用户；超级管理员可进入任意正常角色 */
    private SysRole resolveSelectedRole(Long userId, Long roleId) {
        SysRole role = roleMapper.selectByPrimaryKey(roleId);
        if (role == null || !Byte.valueOf((byte) 0).equals(role.getStatus())) {
            return null;
        }
        if (roleMapper.countUserRole(userId, roleId) > 0) {
            return role;
        }
        if (roleMapper.countUserRoleByCode(userId, "ROLE_ADMIN") > 0) {
            return role;
        }
        return null;
    }
}
