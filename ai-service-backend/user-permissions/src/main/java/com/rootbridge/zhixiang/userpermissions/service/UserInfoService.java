package com.rootbridge.zhixiang.userpermissions.service;


import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;

public interface UserInfoService  {

    ReturnInformation Login(String username, String password, boolean encrypted);

    ReturnInformation Register(SysUser sysUser, boolean encrypted);

    ReturnInformation logout(Long userId, String jti);

    /** 切换当前登录所选角色：吊销旧会话并签发携带新角色的访问令牌 */
    ReturnInformation switchRole(Long userId, String oldJti, Long roleId);

    ReturnInformation changePassword(Long userId, String oldPassword, String newPassword, boolean encrypted);

}
