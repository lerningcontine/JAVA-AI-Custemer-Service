package com.rootbridge.zhixiang.userpermissions.service;


import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;

public interface UserInfoService  {

    ReturnInformation Login(String username, String password, boolean encrypted);

    ReturnInformation Register(SysUser sysUser, boolean encrypted);

    ReturnInformation logout(Long userId, String jti);

    ReturnInformation changePassword(Long userId, String oldPassword, String newPassword, boolean encrypted);

}
