package com.rootbridge.zhixiang.userpermissions.service.impl;

import cn.hutool.core.util.IdUtil;
import com.rootbridge.zhixiang.userpermissions.entity.LoginResponse;
import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserExample;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserRole;
import com.rootbridge.zhixiang.userpermissions.mapper.SysUserMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysUserRoleMapper;
import com.rootbridge.zhixiang.userpermissions.service.PasswordCryptoService;
import com.rootbridge.zhixiang.userpermissions.service.SessionManager;
import com.rootbridge.zhixiang.userpermissions.service.UserInfoService;
import com.rootbridge.zhixiang.userpermissions.utils.JwtUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Date;

@Service
public class UserInfoServiceImpl  implements UserInfoService {

    @Autowired
    private  SysUserMapper sysUserMapper;

    @Autowired
    private  SysUserRoleMapper sysUserRoleMapper;

    @Value("${default.depTid}")
    private Long  depTid;

    /** 新注册用户默认角色：ROLE_USER(id=3) */
    @Value("${default.role-id:3}")
    private Long defaultRoleId;

    @Autowired
    private  BCryptPasswordEncoder passwordEncoder;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private SessionManager sessionManager;

    @Autowired
    private PasswordCryptoService passwordCryptoService;


    @Override
    public ReturnInformation Login(String username, String password, boolean encrypted) {
        if(!StringUtils.hasText(username) ) return ReturnInformation.of(0, null, "用户名不能为空");

        if(!StringUtils.hasText(password)) return ReturnInformation.of(0, null, "密码不能为空");

        // 前端用 RSA 公钥加密密码（encrypted=true）时先解密；明文提交时原样返回
        password = passwordCryptoService.resolvePassword(password, encrypted);

        SysUser userInformation =  sysUserMapper.selectByUserName(username);

        if (userInformation==null) return ReturnInformation.of(0, null, "用户不存在");

        if(!Byte.valueOf((byte) 0).equals(userInformation.getStatus()) || !Byte.valueOf((byte) 0).equals(userInformation.getIsDeleted())) return ReturnInformation.of(403, null, "账号已禁用");

        if (!passwordEncoder.matches(password, userInformation.getPasswordHash())) {
            return ReturnInformation.of(0, null, "用户名或密码错误");
        }

        String jti = jwtUtil.newJti();
        Date expiresAt = jwtUtil.computeExpiry();
        String accessToken = jwtUtil.createToken(userInformation.getId(), userInformation.getUsername(), jti, expiresAt);

        // 白名单会话：登录成功必须先在 Redis 建会话，写入失败不发 token，避免出现「有效 JWT 但无会话」
        boolean sessionCreated = sessionManager.createSession(
                userInformation.getId(), userInformation.getUsername(), jti, expiresAt.getTime() / 1000);
        if (!sessionCreated) {
            return ReturnInformation.of(503, null, "认证服务暂不可用，请稍后重试");
        }

        // 并发兜底：写会话期间账号可能刚好被停用/删除，此时撤销刚建的会话并拒绝登录
        SysUser latest = sysUserMapper.selectByPrimaryKey(userInformation.getId());
        if (latest == null
                || !Byte.valueOf((byte) 0).equals(latest.getStatus())
                || !Byte.valueOf((byte) 0).equals(latest.getIsDeleted())) {
            sessionManager.deleteSession(userInformation.getId(), jti);
            return ReturnInformation.of(403, null, "账号已禁用");
        }

        LoginResponse resp= new LoginResponse(accessToken, userInformation.getId(), userInformation.getUsername(), userInformation.getNickname());

        return ReturnInformation.of(200, resp, "登陆成功");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ReturnInformation Register(SysUser sysUser, boolean encrypted) {

        if(sysUser == null) return ReturnInformation.of(0, null, "输入参数不能为空");
        String username = sysUser.getUsername() == null ? "" : sysUser.getUsername().trim();
        String rawPassword = sysUser.getPasswordHash() == null ? "" : sysUser.getPasswordHash().trim();

        if (!StringUtils.hasText(username) || !StringUtils.hasText(rawPassword)) {
            return ReturnInformation.of(0, null, "用户名或密码不能为空");
        }

        // encrypted=true 时 passwordHash 里是 RSA 密文，先解密再做长度等校验
        rawPassword = passwordCryptoService.resolvePassword(rawPassword, encrypted);

        if((rawPassword).length()<6 || rawPassword.length()>20) return  ReturnInformation.of(0, null, "密码长度不符合规范");

        SysUserExample sysUserExample = new SysUserExample();
        sysUserExample.createCriteria().andUsernameEqualTo(username);
        if (sysUserMapper.countByExample(sysUserExample) > 0) {
            return ReturnInformation.of(409, null, "用户名已存在");
        }
        SysUser newUser = new SysUser();
        newUser.setId(IdUtil.getSnowflakeNextId());
        newUser.setUsername(username);
        newUser.setPasswordHash(passwordEncoder.encode(rawPassword));
        String nickname = sysUser.getNickname() == null ? "" : sysUser.getNickname().trim();
        newUser.setNickname(StringUtils.hasText(nickname) ? nickname : username);
        // 唯一索引 uk_email / uk_phone 不允许重复空串，但允许多个 NULL：选填留空必须写 null
        newUser.setEmail(blankToNull(sysUser.getEmail()));
        newUser.setPhone(blankToNull(sysUser.getPhone()));
        newUser.setStatus((byte) 0);                            // 正常
        newUser.setDeptId(depTid);
        newUser.setIsDeleted((byte) 0);                         // 未删除
        Date now = new Date();
        newUser.setCreatedAt(now);
        newUser.setUpdatedAt(now);
        if (sysUserMapper.insert(newUser) != 1) {
            return ReturnInformation.of(500, null, "注册失败");
        }
        // 新用户默认绑定 ROLE_USER，保证注册后登录可见菜单与数据
        SysUserRole userRole = new SysUserRole();
        userRole.setId(IdUtil.getSnowflakeNextId());
        userRole.setUserId(newUser.getId());
        userRole.setRoleId(defaultRoleId);
        userRole.setCreatedAt(now);
        sysUserRoleMapper.insertSelective(userRole);
        // 唯一键冲突抛出 DuplicateKeyException，由 @Transactional 回滚并由 GlobalExceptionHandler 返回 409
        return ReturnInformation.of(200, null, "注册成功");
    }

    @Override
    public ReturnInformation logout(Long userId, String jti) {
        if (!StringUtils.hasText(jti)) {
            return ReturnInformation.of(400, null, "缺少会话标识");
        }
        sessionManager.deleteSession(userId, jti);
        return ReturnInformation.of(200, null, "退出成功");
    }

    @Override
    public ReturnInformation changePassword(Long userId, String oldPassword, String newPassword, boolean encrypted) {
        if (!StringUtils.hasText(oldPassword) || !StringUtils.hasText(newPassword)) {
            return ReturnInformation.of(400, null, "原密码和新密码不能为空");
        }
        oldPassword = passwordCryptoService.resolvePassword(oldPassword, encrypted);
        newPassword = passwordCryptoService.resolvePassword(newPassword, encrypted);
        if (newPassword.length() < 6 || newPassword.length() > 20) {
            return ReturnInformation.of(400, null, "新密码长度需为 6~20 位");
        }
        SysUser user = sysUserMapper.selectByPrimaryKey(userId);
        if (user == null || !Byte.valueOf((byte) 0).equals(user.getIsDeleted())) {
            return ReturnInformation.of(404, null, "用户不存在");
        }
        if (!passwordEncoder.matches(oldPassword, user.getPasswordHash())) {
            return ReturnInformation.of(400, null, "原密码错误");
        }
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            return ReturnInformation.of(400, null, "新密码不能与原密码相同");
        }
        SysUser update = new SysUser();
        update.setId(userId);
        update.setPasswordHash(passwordEncoder.encode(newPassword));
        update.setUpdatedAt(new Date());
        sysUserMapper.updateByPrimaryKeySelective(update);
        // 改密后作废该用户所有会话（含当前设备）：本次请求已过网关，正常返回 200，下一次请求起旧 token 全部 401
        sessionManager.revokeAll(userId);
        return ReturnInformation.of(200, null, "密码已修改，请重新登录");
    }

    private String blankToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }
}
