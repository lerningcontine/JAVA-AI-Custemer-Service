package com.rootbridge.zhixiang.userpermissions.service.impl;

import cn.hutool.core.util.IdUtil;
import com.rootbridge.zhixiang.userpermissions.entity.LoginResponse;
import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserExample;
import com.rootbridge.zhixiang.userpermissions.entity.SysUserRole;
import com.rootbridge.zhixiang.userpermissions.mapper.SysUserMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysUserRoleMapper;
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


    @Override
    public ReturnInformation Login(String username, String password) {
        System.out.println("进入登陆service");
        if(!StringUtils.hasText(username) ) return ReturnInformation.of(0, null, "用户名不能为空");

        if(!StringUtils.hasText(password)) return ReturnInformation.of(0, null, "密码不能为空");

        SysUser userInformation =  sysUserMapper.selectByUserName(username);

        if (userInformation==null) return ReturnInformation.of(0, null, "用户不存在");

        if(!Byte.valueOf((byte) 0).equals(userInformation.getStatus()) || !Byte.valueOf((byte) 0).equals(userInformation.getIsDeleted())) return ReturnInformation.of(403, null, "账号已禁用");

        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

        if (!encoder.matches(password, userInformation.getPasswordHash()))  return ReturnInformation.of(0, userInformation, "用户名或密码错误");

        String accessToken = jwtUtil.createToken(userInformation.getId(), userInformation.getUsername());

        LoginResponse resp= new LoginResponse(accessToken, userInformation.getId(), userInformation.getUsername(), userInformation.getNickname());

        return ReturnInformation.of(200, resp, "登陆成功");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ReturnInformation Register(SysUser sysUser) {

        if(sysUser == null) return ReturnInformation.of(0, null, "输入参数不能为空");
        String username = sysUser.getUsername() == null ? "" : sysUser.getUsername().trim();
        String rawPassword = sysUser.getPasswordHash() == null ? "" : sysUser.getPasswordHash().trim();

        if (!StringUtils.hasText(username) || !StringUtils.hasText(rawPassword)) {
            return ReturnInformation.of(0, null, "用户名或密码不能为空");
        }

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

    private String blankToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }
}
