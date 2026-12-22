package com.rootbridge.zhixiang.userpermissions.controller;

import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;
import com.rootbridge.zhixiang.userpermissions.service.UserInfoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

@RequestMapping("/user_into")
@RestController
public class UserInfo {

    @Autowired
    UserInfoService userInfoService;

    @PostMapping("/login")
    public ReturnInformation login(@RequestParam("username") String username,
                                   @RequestParam("password") String password) {
        return userInfoService.Login(username,  password);

    }

    @PostMapping("/register")
    public ReturnInformation register(@RequestBody SysUser sysUser) {

        return userInfoService.Register(sysUser);
    }
}
