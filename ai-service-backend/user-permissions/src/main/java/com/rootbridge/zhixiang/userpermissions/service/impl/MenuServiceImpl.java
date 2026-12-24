package com.rootbridge.zhixiang.userpermissions.service.impl;

import com.rootbridge.zhixiang.userpermissions.entity.MenuVO;
import com.rootbridge.zhixiang.userpermissions.entity.SysPermission;
import com.rootbridge.zhixiang.userpermissions.entity.UserMenuVO;
import com.rootbridge.zhixiang.userpermissions.mapper.SysPermissionMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysRoleMapper;
import com.rootbridge.zhixiang.userpermissions.service.MenuService;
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

    @Override
    public UserMenuVO getUserMenus(Long userId) {
        UserMenuVO result = new UserMenuVO();
        if (userId == null) {
            return result;
        }

        List<SysPermission> perms = permissionMapper.selectByUserId(userId);
        result.setRoles(roleMapper.selectRoleCodesByUserId(userId));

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
}
