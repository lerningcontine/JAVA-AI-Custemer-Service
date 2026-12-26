package com.rootbridge.zhixiang.userpermissions.controller;

import cn.hutool.core.util.IdUtil;
import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.SysRole;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserExample;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserRole;
import com.rootbridge.zhixiang.userpermissions.entity.UserVO;
import com.rootbridge.zhixiang.userpermissions.mapper.SysRoleMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysUserMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysUserRoleMapper;
import com.rootbridge.zhixiang.userpermissions.service.AuthzService;
import com.rootbridge.zhixiang.userpermissions.service.PasswordCryptoService;
import com.rootbridge.zhixiang.userpermissions.service.SessionManager;
import java.util.Date;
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

/** 用户数据管理：查询按角色 data_scope 隔离，写操作按 RBAC 权限码强制校验 */
@RestController
@RequestMapping("/system_front")
public class UserManageController {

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

    /** 新增用户默认绑定 ROLE_USER(id=3)，与注册流程保持一致 */
    @Value("${default.role-id:3}")
    private Long defaultRoleId;

    /** 超级管理员/管理员(data_scope=1) 看全部；普通用户(data_scope=4) 仅看本人 */
    @GetMapping("/users")
    public ReturnInformation list(@RequestHeader("X-User-Id") Long userId) {
        Integer scope = authzService.getDataScope(userId);
        List<UserVO> users = userMapper.selectUsersByScope(userId, scope);
        return ReturnInformation.of(200, users, "ok");
    }

    /** 新增用户：需要 user:add 权限码（仅超级管理员拥有），同时绑定默认角色 */
    @PostMapping("/users")
    @Transactional(rollbackFor = Exception.class)
    public ReturnInformation create(@RequestHeader("X-User-Id") Long operatorId,
                                    @RequestBody Map<String, Object> body) {
        authzService.requirePermission(operatorId, "user:add");
        String username = str(body.get("username"));
        if (username.isEmpty()) {
            throw new IllegalArgumentException("用户名不能为空");
        }
        SysUserExample existExample = new SysUserExample();
        existExample.createCriteria().andUsernameEqualTo(username);
        if (userMapper.countByExample(existExample) > 0) {
            return ReturnInformation.of(409, null, "用户名已存在");
        }

        Long roleId = defaultRoleId;
        String roleIdStr = str(body.get("roleId"));
        if (!roleIdStr.isEmpty()) {
            try {
                roleId = Long.valueOf(roleIdStr);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("角色 ID 不合法");
            }
        }
        SysRole role = roleMapper.selectByPrimaryKey(roleId);
        if (role == null || !Byte.valueOf((byte) 0).equals(role.getStatus())) {
            throw new IllegalArgumentException("指定角色不存在或已停用");
        }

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
        SysUserRole userRole = new SysUserRole();
        userRole.setId(IdUtil.getSnowflakeNextId());
        userRole.setUserId(user.getId());
        userRole.setRoleId(roleId);
        userRole.setCreatedAt(now);
        userRoleMapper.insertSelective(userRole);
        return ReturnInformation.of(200, user.getId(), "新增成功");
    }

    /** 编辑用户：需要 user:edit 权限码；停用账号会作废该用户全部 Redis 会话，旧 token 立即失效 */
    @PutMapping("/users/{id}")
    public ReturnInformation update(@RequestHeader("X-User-Id") Long operatorId,
                                    @PathVariable Long id,
                                    @RequestBody Map<String, Object> body) {
        authzService.requirePermission(operatorId, "user:edit");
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

    /** 删除用户（逻辑删除）：需要 user:delete 权限码；同时作废该用户全部会话 */
    @DeleteMapping("/users/{id}")
    public ReturnInformation delete(@RequestHeader("X-User-Id") Long operatorId,
                                    @PathVariable Long id) {
        authzService.requirePermission(operatorId, "user:delete");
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
                                     @PathVariable Long id) {
        authzService.requirePermission(operatorId, "user:edit");
        SysUser user = userMapper.selectByPrimaryKey(id);
        if (user == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        int removed = sessionManager.revokeAll(id);
        return ReturnInformation.of(200, removed, "已强制下线该用户全部设备");
    }

    private String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private String blankToNull(Object value) {
        String s = str(value);
        return s.isEmpty() ? null : s;
    }
}
