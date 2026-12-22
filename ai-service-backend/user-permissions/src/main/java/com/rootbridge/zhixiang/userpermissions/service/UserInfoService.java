package com.rootbridge.zhixiang.userpermissions.service;


import com.rootbridge.zhixiang.userpermissions.controller.UserInfo;
import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;

public interface UserInfoService  {

    ReturnInformation Login(String username, String password);

    ReturnInformation  Register(SysUser sysUser);


}
