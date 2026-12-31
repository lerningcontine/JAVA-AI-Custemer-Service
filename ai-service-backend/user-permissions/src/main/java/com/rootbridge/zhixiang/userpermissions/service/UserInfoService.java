package com.rootbridge.zhixiang.userpermissions.service;


import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;

import java.util.Map;

public interface UserInfoService  {

    ReturnInformation Login(String username, String password, boolean encrypted);

    ReturnInformation Register(SysUser sysUser, boolean encrypted);

    ReturnInformation logout(Long userId, String jti);

    /** 切换当前登录所选角色：吊销旧会话并签发携带新角色的访问令牌 */
    ReturnInformation switchRole(Long userId, String oldJti, Long roleId);

    ReturnInformation changePassword(Long userId, String oldPassword, String newPassword, boolean encrypted);

    /** 当前登录用户的个人资料（不返回密码等敏感字段） */
    ReturnInformation currentUser(Long userId);

    /** 修改当前登录用户的基础资料：昵称、真实姓名、邮箱、手机号 */
    ReturnInformation updateProfile(Long userId, Map<String, Object> body);

}
