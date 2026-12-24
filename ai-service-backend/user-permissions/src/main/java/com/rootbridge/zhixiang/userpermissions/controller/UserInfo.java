package com.rootbridge.zhixiang.userpermissions.controller;

import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;
import com.rootbridge.zhixiang.userpermissions.service.UserInfoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.concurrent.TimeUnit;

@RequestMapping("/user_into")
@RestController
public class UserInfo {

    @Autowired
    UserInfoService userInfoService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @PostMapping("/login")
    public ReturnInformation login(@RequestParam("username") String username,
                                   @RequestParam("password") String password) {
        return userInfoService.Login(username,  password);

    }

    @PostMapping("/register")
    public ReturnInformation register(@RequestBody SysUser sysUser) {

        return userInfoService.Register(sysUser);
    }

    @PostMapping("/logout")
    public ReturnInformation logout(@RequestHeader("X-Jti") String jti,
                                    @RequestHeader("X-Exp") long expSeconds) {
        long ttl = Math.max(1, expSeconds - System.currentTimeMillis() / 1000);
        redisTemplate.opsForValue().set("jwt:blacklist:" + jti, "1", ttl, TimeUnit.SECONDS);
        return ReturnInformation.of(200, null, "退出成功");
    }
}
