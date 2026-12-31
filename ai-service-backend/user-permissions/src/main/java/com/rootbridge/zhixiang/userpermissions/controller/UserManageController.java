package com.rootbridge.zhixiang.userpermissions.controller;

import cn.hutool.core.util.IdUtil;
import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.RoleVO;
import com.rootbridge.zhixiang.userpermissions.entity.SysRole;
import com.rootbridge.zhixiang.userpermissions.entity.SysRoleExample;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserExample;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserRole;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserRoleExample;
import com.rootbridge.zhixiang.userpermissions.entity.UserVO;
import com.rootbridge.zhixiang.userpermissions.mapper.SysRoleMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysUserMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysUserRoleMapper;
import com.rootbridge.zhixiang.userpermissions.service.AuthzService;
import com.rootbridge.zhixiang.userpermissions.service.PasswordCryptoService;
import com.rootbridge.zhixiang.userpermissions.service.RoleManageService;
import com.rootbridge.zhixiang.userpermissions.service.SessionManager;
import com.rootbridge.zhixiang.userpermissions.service.SystemSettingService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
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
 * 用户数据管理：查询按当前进入角色的 data_scope 隔离，写操作按当前角色的权限码强制校验。
 * 一个账号可绑定多个角色（sys_user_role），登录时由用户选择以哪个角色进入系统；
 * 超级管理员（ROLE_ADMIN）默认拥有全部权限，可在此为用户分配多个角色。
 */
@RestController
@RequestMapping("/system_front")
public class UserManageController {

    private static final String ADMIN_ROLE_CODE = "ROLE_ADMIN";

    @Autowired
    private SysUserMapper userMapper;

    @Autowired
    private AuthzService authzService;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    @Autowired
    private SysUserRoleMapper userRoleMapper;

    @Autowired
    private SysRoleMapper roleMapper;

    @Autowired
    private SessionManager sessionManager;

    @Autowired
    private PasswordCryptoService passwordCryptoService;

    @Autowired
    private RoleManageService roleManageService;

    @Autowired
    private SystemSettingService systemSettingService;

    /**
     * 全部角色（含停用），供角色管理页与用户管理分配角色时选择。
     * 返回字段包含 docLevel / permIds / builtin / userCount / status 等；
     * 用户管理页只展示 status=0 的正常角色。
     */
    @GetMapping("/roles")
    public ReturnInformation roles() {
        return ReturnInformation.of(200, roleManageService.listRoles(), "ok");
    }

    /** 超级管理员/管理员(data_scope=1) 看全部；普通角色(data_scope=4) 仅看本人 */
    @GetMapping("/users")
    public ReturnInformation list(@RequestHeader("X-User-Id") Long userId,
                                  @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader) {
        Integer scope = authzService.getDataScope(userId, parseRoleId(roleIdHeader));
        List<UserVO> users = userMapper.selectUsersByScope(userId, scope);
        return ReturnInformation.of(200, users, "ok");
    }

    /** 新增用户：需要 user:add 权限码（仅超级管理员拥有），支持 roleIds 多角色，未传时绑定系统设置中的默认角色 */
    @PostMapping("/users")
    @Transactional(rollbackFor = Exception.class)
    public ReturnInformation create(@RequestHeader("X-User-Id") Long operatorId,
                                    @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader,
                                    @RequestBody Map<String, Object> body) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "user:add");
        String username = str(body.get("username"));
        if (username.isEmpty()) {
            throw new IllegalArgumentException("用户名不能为空");
        }
        SysUserExample existExample = new SysUserExample();
        existExample.createCriteria().andUsernameEqualTo(username);
        if (userMapper.countByExample(existExample) > 0) {
            return ReturnInformation.of(409, null, "用户名已存在");
        }

        List<Long> roleIds = resolveRoleIds(body, systemSettingService.getDefaultRoleId());

        Date now = new Date();
        String nickname = str(body.get("nickname"));
        String rawPassword = str(body.get("password"));
        if (rawPassword.isEmpty()) {
            rawPassword = "123456";
        } else if (Boolean.parseBoolean(str(body.get("encrypted")))) {
            // 前端传 encrypted=true 时 password 为 RSA 密文，解出明文后再 BCrypt
            rawPassword = passwordCryptoService.resolvePassword(rawPassword, true);
        }
        SysUser user = new SysUser();
        user.setId(IdUtil.getSnowflakeNextId());
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setNickname(nickname.isEmpty() ? username : nickname);
        user.setEmail(blankToNull(body.get("email")));
        user.setPhone(blankToNull(body.get("phone")));
        user.setStatus(Byte.valueOf((byte) 0));
        user.setIsDeleted(Byte.valueOf((byte) 0));
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        userMapper.insertSelective(user);

        // 关键：必须写 sys_user_role，否则新用户无任何菜单与权限，登录后会落到 404
        for (Long roleId : roleIds) {
            SysUserRole userRole = new SysUserRole();
            userRole.setId(IdUtil.getSnowflakeNextId());
            userRole.setUserId(user.getId());
            userRole.setRoleId(roleId);
            userRole.setCreatedAt(now);
            userRoleMapper.insertSelective(userRole);
        }
        return ReturnInformation.of(200, user.getId(), "新增成功");
    }

    /** 编辑用户：需要 user:edit 权限码；停用账号会作废该用户全部 Redis 会话，旧 token 立即失效 */
    @PutMapping("/users/{id}")
    public ReturnInformation update(@RequestHeader("X-User-Id") Long operatorId,
                                    @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader,
                                    @PathVariable Long id,
                                    @RequestBody Map<String, Object> body) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "user:edit");
        SysUser user = userMapper.selectByPrimaryKey(id);
        if (user == null || Integer.valueOf(1).equals(user.getIsDeleted().intValue())) {
            throw new IllegalArgumentException("用户不存在");
        }
        Byte newStatus = null;
        if (body.containsKey("status")) {
            String s = str(body.get("status"));
            if (!"0".equals(s) && !"1".equals(s)) {
                throw new IllegalArgumentException("状态值不合法（0 正常，1 停用）");
            }
            newStatus = Byte.valueOf(s);
            if (operatorId.equals(id) && newStatus.byteValue() != 0) {
                throw new IllegalArgumentException("不能停用当前登录账号");
            }
        }
        if (body.containsKey("nickname")) user.setNickname(str(body.get("nickname")));
        if (body.containsKey("email")) user.setEmail(blankToNull(body.get("email")));
        if (body.containsKey("phone")) user.setPhone(blankToNull(body.get("phone")));
        if (newStatus != null) user.setStatus(newStatus);
        user.setUpdatedAt(new Date());
        userMapper.updateByPrimaryKeySelective(user);

        // 目标账号处于停用状态时清空其全部会话；幂等，重试本接口也会再次执行
        if (newStatus != null && newStatus.byteValue() != 0) {
            sessionManager.revokeAll(id);
        }
        return ReturnInformation.of(200, null, "修改成功");
    }

    /**
     * 给用户分配角色（多选，覆盖式替换）：需要 user:edit 权限码（超级管理员默认拥有）。
     * 角色变化后吊销该用户全部会话，下次登录时按新角色列表选择进入。
     */
    @PutMapping("/users/{id}/roles")
    @Transactional(rollbackFor = Exception.class)
    public ReturnInformation assignRoles(@RequestHeader("X-User-Id") Long operatorId,
                                         @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader,
                                         @PathVariable Long id,
                                         @RequestBody Map<String, Object> body) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "user:edit");
        SysUser user = userMapper.selectByPrimaryKey(id);
        if (user == null || Integer.valueOf(1).equals(user.getIsDeleted().intValue())) {
            throw new IllegalArgumentException("用户不存在");
        }
        List<Long> roleIds = new ArrayList<>(new LinkedHashSet<>(parseRoleIdList(body.get("roleIds"))));
        if (roleIds.isEmpty()) {
            throw new IllegalArgumentException("至少选择一个角色");
        }
        List<SysRole> targetRoles = new ArrayList<>();
        for (Long rid : roleIds) {
            SysRole role = roleMapper.selectByPrimaryKey(rid);
            if (role == null || !Byte.valueOf((byte) 0).equals(role.getStatus())) {
                throw new IllegalArgumentException("指定角色不存在或已停用：" + rid);
            }
            targetRoles.add(role);
        }
        // 防止超级管理员把自己降级后无人可管理系统：不能移除当前操作者自己的 ROLE_ADMIN
        if (operatorId.equals(id) && roleMapper.countUserRoleByCode(id, ADMIN_ROLE_CODE) > 0) {
            boolean keepAdmin = targetRoles.stream().anyMatch(r -> ADMIN_ROLE_CODE.equals(r.getRoleCode()));
            if (!keepAdmin) {
                throw new IllegalArgumentException("不能移除当前登录账号的超级管理员角色");
            }
        }

        SysUserRoleExample example = new SysUserRoleExample();
        example.createCriteria().andUserIdEqualTo(id);
        userRoleMapper.deleteByExample(example);
        Date now = new Date();
        for (SysRole role : targetRoles) {
            SysUserRole userRole = new SysUserRole();
            userRole.setId(IdUtil.getSnowflakeNextId());
            userRole.setUserId(id);
            userRole.setRoleId(role.getId());
            userRole.setCreatedAt(now);
            userRoleMapper.insertSelective(userRole);
        }
        // 角色变化后吊销该用户全部会话（含当前管理员自己）：旧 token 立即失效，需重新登录并选择角色
        sessionManager.revokeAll(id);
        return ReturnInformation.of(200, null, "角色分配成功，该用户需重新登录");
    }

    /** 删除用户（逻辑删除）：需要 user:delete 权限码；同时作废该用户全部会话 */
    @DeleteMapping("/users/{id}")
    public ReturnInformation delete(@RequestHeader("X-User-Id") Long operatorId,
                                    @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader,
                                    @PathVariable Long id) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "user:delete");
        if (operatorId.equals(id)) {
            throw new IllegalArgumentException("不能删除当前登录账号");
        }
        SysUser user = userMapper.selectByPrimaryKey(id);
        if (user == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        if (Integer.valueOf(1).equals(user.getIsDeleted().intValue())) {
            // 已删除账号仍清一次会话，支持「上次会话清理失败后重试」幂等
            sessionManager.revokeAll(id);
            return ReturnInformation.of(200, null, "删除成功");
        }
        user.setIsDeleted(Byte.valueOf((byte) 1));
        user.setUpdatedAt(new Date());
        userMapper.updateByPrimaryKeySelective(user);
        sessionManager.revokeAll(id);
        return ReturnInformation.of(200, null, "删除成功");
    }

    /** 强制下线：作废该用户全部设备会话，账号本身保持启用 */
    @PostMapping("/users/{id}/kickout")
    public ReturnInformation kickout(@RequestHeader("X-User-Id") Long operatorId,
                                     @RequestHeader(value = "X-Role-Id", required = false) String roleIdHeader,
                                     @PathVariable Long id) {
        authzService.requirePermission(operatorId, parseRoleId(roleIdHeader), "user:edit");
        SysUser user = userMapper.selectByPrimaryKey(id);
        if (user == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        int removed = sessionManager.revokeAll(id);
        return ReturnInformation.of(200, removed, "已强制下线该用户全部设备");
    }

    /** 解析网关注入的当前角色 ID（旧 token 无该请求头时返回 null，按合并全部角色处理） */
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

    /** 解析 roleIds（数组或逗号分隔字符串）为 Long 列表 */
    private List<Long> parseRoleIdList(Object raw) {
        List<Long> roleIds = new ArrayList<>();
        if (raw instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item == null || String.valueOf(item).isBlank()) {
                    continue;
                }
                roleIds.add(toRoleId(item));
            }
        } else if (raw instanceof String text && !text.isBlank()) {
            for (String part : text.split(",")) {
                if (!part.isBlank()) {
                    roleIds.add(toRoleId(part));
                }
            }
        }
        return roleIds;
    }

    private Long toRoleId(Object value) {
        try {
            return Long.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("角色 ID 不合法");
        }
    }

    /** 新增用户时解析角色列表：优先 roleIds 数组，其次单个 roleId，缺省使用默认角色；并校验角色有效 */
    private List<Long> resolveRoleIds(Map<String, Object> body, Long fallbackRoleId) {
        LinkedHashSet<Long> unique = new LinkedHashSet<>(parseRoleIdList(body.get("roleIds")));
        if (unique.isEmpty()) {
            String single = str(body.get("roleId"));
            if (!single.isEmpty()) {
                unique.add(toRoleId(single));
            }
        }
        if (unique.isEmpty()) {
            unique.add(fallbackRoleId);
        }
        for (Long rid : unique) {
            SysRole role = roleMapper.selectByPrimaryKey(rid);
            if (role == null || !Byte.valueOf((byte) 0).equals(role.getStatus())) {
                throw new IllegalArgumentException("指定角色不存在或已停用：" + rid);
            }
        }
        return new ArrayList<>(unique);
    }

    private String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private String blankToNull(Object value) {
        String s = str(value);
        return s.isEmpty() ? null : s;
    }
}
