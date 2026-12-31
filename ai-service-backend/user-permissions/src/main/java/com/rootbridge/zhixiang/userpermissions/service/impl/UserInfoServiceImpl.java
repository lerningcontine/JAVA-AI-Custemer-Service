package com.rootbridge.zhixiang.userpermissions.service.impl;

import cn.hutool.core.util.IdUtil;
import com.rootbridge.zhixiang.userpermissions.entity.LoginResponse;
import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.RoleVO;
import com.rootbridge.zhixiang.userpermissions.entity.SysRole;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserExample;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserRole;
import com.rootbridge.zhixiang.userpermissions.mapper.SysRoleMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysUserMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysUserRoleMapper;
import com.rootbridge.zhixiang.userpermissions.service.PasswordCryptoService;
import com.rootbridge.zhixiang.userpermissions.service.SessionManager;
import com.rootbridge.zhixiang.userpermissions.service.SystemSettingService;
import com.rootbridge.zhixiang.userpermissions.service.UserInfoService;
import com.rootbridge.zhixiang.userpermissions.utils.JwtUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class UserInfoServiceImpl  implements UserInfoService {

    @Autowired
    private  SysUserMapper sysUserMapper;

    @Autowired
    private  SysUserRoleMapper sysUserRoleMapper;

    @Autowired
    private SysRoleMapper sysRoleMapper;

    @Value("${default.depTid}")
    private Long  depTid;

    @Autowired
    private SystemSettingService systemSettingService;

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

        // 登录成功后返回该账号拥有的全部角色，前端多角色时由用户选择进入系统的角色（再调用 switch-role）
        List<SysRole> roles = sysRoleMapper.selectActiveRolesByUserId(userInformation.getId());
        if (roles.isEmpty()) {
            return ReturnInformation.of(403, null, "账号未分配角色，请联系管理员");
        }
        SysRole defaultRole = roles.get(0);

        String jti = jwtUtil.newJti();
        Date expiresAt = jwtUtil.computeExpiry();
        String accessToken = jwtUtil.createToken(userInformation.getId(), userInformation.getUsername(),
                defaultRole.getId(), defaultRole.getRoleCode(), jti, expiresAt);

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

        // 记录最近一次登录时间，供「个人中心」展示（只更新该字段，不触碰密码等其它列）
        SysUser loginStamp = new SysUser();
        loginStamp.setId(userInformation.getId());
        loginStamp.setLastLoginTime(new Date());
        sysUserMapper.updateByPrimaryKeySelective(loginStamp);

        LoginResponse resp = buildLoginResponse(accessToken, userInformation, defaultRole, roles);

        return ReturnInformation.of(200, resp, "登陆成功");
    }

    /** 以指定角色签发新 token 并返回（登录默认角色 / 切换角色共用） */
    private LoginResponse buildLoginResponse(String accessToken, SysUser user, SysRole currentRole, List<SysRole> roles) {
        List<RoleVO> roleVOs = new ArrayList<>();
        for (SysRole r : roles) {
            roleVOs.add(RoleVO.of(r));
        }
        return new LoginResponse(accessToken, user.getId(), user.getUsername(), user.getNickname(),
                RoleVO.of(currentRole), roleVOs);
    }

    @Override
    public ReturnInformation switchRole(Long userId, String oldJti, Long roleId) {
        if (roleId == null) {
            return ReturnInformation.of(400, null, "请选择要切换的角色");
        }
        SysUser user = sysUserMapper.selectByPrimaryKey(userId);
        if (user == null
                || !Byte.valueOf((byte) 0).equals(user.getStatus())
                || !Byte.valueOf((byte) 0).equals(user.getIsDeleted())) {
            return ReturnInformation.of(403, null, "账号不存在或已禁用");
        }
        SysRole target = sysRoleMapper.selectByPrimaryKey(roleId);
        if (target == null || !Byte.valueOf((byte) 0).equals(target.getStatus())) {
            return ReturnInformation.of(400, null, "角色不存在或已停用");
        }
        // 只能切换到分配给自己的角色；超级管理员可切换任意正常角色
        boolean owned = sysRoleMapper.countUserRole(userId, roleId) > 0;
        boolean isAdmin = sysRoleMapper.countUserRoleByCode(userId, "ROLE_ADMIN") > 0;
        if (!owned && !isAdmin) {
            return ReturnInformation.of(403, null, "当前账号未分配该角色");
        }
        List<SysRole> roles = new ArrayList<>(sysRoleMapper.selectActiveRolesByUserId(userId));
        if (roles.stream().noneMatch(r -> roleId.equals(r.getId()))) {
            roles.add(0, target);
        }

        String newJti = jwtUtil.newJti();
        Date expiresAt = jwtUtil.computeExpiry();
        String accessToken = jwtUtil.createToken(userId, user.getUsername(),
                target.getId(), target.getRoleCode(), newJti, expiresAt);
        boolean sessionCreated = sessionManager.createSession(
                userId, user.getUsername(), newJti, expiresAt.getTime() / 1000);
        if (!sessionCreated) {
            return ReturnInformation.of(503, null, "认证服务暂不可用，请稍后重试");
        }
        // 新会话建立成功后再吊销旧会话（旧 token 立即失效），避免切换失败导致掉线
        if (StringUtils.hasText(oldJti)) {
            try {
                sessionManager.deleteSession(userId, oldJti);
            } catch (Exception ignored) {
                // 旧会话删除失败不影响新 token 使用，旧 jti 到期后自然失效
            }
        }
        return ReturnInformation.of(200, buildLoginResponse(accessToken, user, target, roles), "角色切换成功");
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
        // 新用户绑定「系统设置 → 默认创建账户的角色」（未设置时回退配置 default.role-id=3 ROLE_USER）
        SysUserRole userRole = new SysUserRole();
        userRole.setId(IdUtil.getSnowflakeNextId());
        userRole.setUserId(newUser.getId());
        userRole.setRoleId(systemSettingService.getDefaultRoleId());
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

    @Override
    public ReturnInformation currentUser(Long userId) {
        SysUser user = sysUserMapper.selectByPrimaryKey(userId);
        if (user == null || !Byte.valueOf((byte) 0).equals(user.getIsDeleted())) {
            return ReturnInformation.of(404, null, "用户不存在");
        }
        return ReturnInformation.of(200, profileView(user), "ok");
    }

    @Override
    public ReturnInformation updateProfile(Long userId, Map<String, Object> body) {
        if (body == null) {
            return ReturnInformation.of(400, null, "请提交要修改的资料");
        }
        SysUser user = sysUserMapper.selectByPrimaryKey(userId);
        if (user == null || !Byte.valueOf((byte) 0).equals(user.getIsDeleted())) {
            return ReturnInformation.of(404, null, "用户不存在");
        }
        if (body.containsKey("nickname")) {
            String nickname = body.get("nickname") == null ? "" : String.valueOf(body.get("nickname")).trim();
            if (!StringUtils.hasText(nickname)) {
                return ReturnInformation.of(400, null, "昵称不能为空");
            }
            if (nickname.length() > 30) {
                return ReturnInformation.of(400, null, "昵称不能超过 30 个字符");
            }
            user.setNickname(nickname);
        }
        if (body.containsKey("realName")) {
            String realName = body.get("realName") == null ? "" : String.valueOf(body.get("realName")).trim();
            if (realName.length() > 30) {
                return ReturnInformation.of(400, null, "真实姓名不能超过 30 个字符");
            }
            user.setRealName(blankToNull(realName));
        }
        if (body.containsKey("email")) {
            String email = body.get("email") == null ? "" : String.valueOf(body.get("email")).trim();
            if (StringUtils.hasText(email)) {
                if (email.length() > 128 || !EMAIL_PATTERN.matcher(email).matches()) {
                    return ReturnInformation.of(400, null, "邮箱格式不正确");
                }
                user.setEmail(email);
            } else {
                // 清空选填项：唯一索引允许多个 NULL，但不能写空串
                user.setEmail(null);
            }
        }
        if (body.containsKey("phone")) {
            String phone = body.get("phone") == null ? "" : String.valueOf(body.get("phone")).trim();
            if (StringUtils.hasText(phone)) {
                if (!PHONE_PATTERN.matcher(phone).matches()) {
                    return ReturnInformation.of(400, null, "手机号格式不正确");
                }
                user.setPhone(phone);
            } else {
                user.setPhone(null);
            }
        }
        user.setUpdatedAt(new Date());
        // 邮箱/手机号唯一索引冲突会抛 DuplicateKeyException，由全局异常处理返回 409
        sysUserMapper.updateByPrimaryKey(user);
        SysUser latest = sysUserMapper.selectByPrimaryKey(userId);
        return ReturnInformation.of(200, profileView(latest == null ? user : latest), "资料已保存");
    }

    /** 个人资料视图：仅返回本人可查看的基础字段（不含密码），雪花 ID 以字符串返回避免前端精度丢失 */
    private Map<String, Object> profileView(SysUser user) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", user.getId() == null ? null : String.valueOf(user.getId()));
        data.put("username", user.getUsername());
        data.put("nickname", user.getNickname());
        data.put("realName", user.getRealName());
        data.put("email", user.getEmail());
        data.put("phone", user.getPhone());
        data.put("avatar", user.getAvatar());
        data.put("deptId", user.getDeptId() == null ? null : String.valueOf(user.getDeptId()));
        data.put("status", user.getStatus());
        data.put("createdAt", user.getCreatedAt());
        data.put("lastLoginTime", user.getLastLoginTime());
        return data;
    }

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^[0-9+\\-]{5,20}$");

    private String blankToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }
}
