package com.rootbridge.zhixiang.userpermissions.controller;

import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import com.rootbridge.zhixiang.userpermissions.entity.SysUser;
import com.rootbridge.zhixiang.userpermissions.service.PasswordCryptoService;
import com.rootbridge.zhixiang.userpermissions.service.UserInfoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RequestMapping("/user_into")
@RestController
public class UserInfo {

    @Autowired
    UserInfoService userInfoService;

    @Autowired
    private PasswordCryptoService passwordCryptoService;

    /** 下发 RSA 公钥（PEM），前端用其加密密码；网关白名单放行，无需登录 */
    @GetMapping("/public-key")
    public ReturnInformation publicKey() {
        return ReturnInformation.of(200, Map.of("publicKey", passwordCryptoService.getPublicKeyPem()), "ok");
    }

    /** 登录：encrypted=true 时 password 为 RSA 密文（Base64），后端用私钥解密；false 兼容明文 */
    @PostMapping("/login")
    public ReturnInformation login(@RequestParam("username") String username,
                                   @RequestParam("password") String password,
                                   @RequestParam(value = "encrypted", required = false, defaultValue = "false") boolean encrypted) {
        return userInfoService.Login(username, password, encrypted);

    }

    /** 注册：encrypted=true 时 body.passwordHash 为 RSA 密文 */
    @PostMapping("/register")
    public ReturnInformation register(@RequestBody SysUser sysUser,
                                      @RequestParam(value = "encrypted", required = false, defaultValue = "false") boolean encrypted) {

        return userInfoService.Register(sysUser, encrypted);
    }

    @PostMapping("/logout")
    public ReturnInformation logout(@RequestHeader("X-User-Id") Long userId,
                                    @RequestHeader("X-Jti") String jti) {
        return userInfoService.logout(userId, jti);
    }

    /** 切换进入系统的角色：按新角色重新签发 token（旧 token 立即失效），角色须已分配给当前账号 */
    @PostMapping("/switch-role")
    public ReturnInformation switchRole(@RequestHeader("X-User-Id") Long userId,
                                        @RequestHeader("X-Jti") String jti,
                                        @RequestParam("roleId") Long roleId) {
        return userInfoService.switchRole(userId, jti, roleId);
    }

    /** 修改密码：更新密码后作废该用户全部会话，下一次请求起旧 token 全部失效 */
    @PostMapping("/change-password")
    public ReturnInformation changePassword(@RequestHeader("X-User-Id") Long userId,
                                            @RequestParam("oldPassword") String oldPassword,
                                            @RequestParam("newPassword") String newPassword,
                                            @RequestParam(value = "encrypted", required = false, defaultValue = "false") boolean encrypted) {
        return userInfoService.changePassword(userId, oldPassword, newPassword, encrypted);
    }

    /** 当前登录用户资料：所有已登录角色均可访问自己的资料（个人中心） */
    @GetMapping("/me")
    public ReturnInformation me(@RequestHeader("X-User-Id") Long userId) {
        return userInfoService.currentUser(userId);
    }

    /** 修改当前登录用户资料（昵称 / 真实姓名 / 邮箱 / 手机号），仅能修改本人 */
    @PutMapping("/profile")
    public ReturnInformation updateProfile(@RequestHeader("X-User-Id") Long userId,
                                           @RequestBody Map<String, Object> body) {
        return userInfoService.updateProfile(userId, body);
    }
}
