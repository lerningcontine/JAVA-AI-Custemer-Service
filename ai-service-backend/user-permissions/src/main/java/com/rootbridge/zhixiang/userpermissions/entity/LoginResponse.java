package com.rootbridge.zhixiang.userpermissions.entity;

import java.util.ArrayList;
import java.util.List;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class LoginResponse {

    private String accessToken;
    private Long userId;
    private String username;
    private String nickname;

    /** 当前 token 生效的角色（登录时为默认角色，switch-role 后为新角色） */
    private Long roleId;
    private String roleCode;
    private String roleName;

    /** 该账号拥有的全部正常角色（按 sort_order 排序），供前端展示角色选择 */
    private List<RoleVO> roles = new ArrayList<>();

    public LoginResponse(String accessToken, Long userId, String username, String nickname) {
        this.accessToken = accessToken;
        this.userId = userId;
        this.username = username;
        this.nickname = nickname;
    }

    public LoginResponse(String accessToken, Long userId, String username, String nickname,
                         RoleVO currentRole, List<RoleVO> roles) {
        this(accessToken, userId, username, nickname);
        if (currentRole != null) {
            this.roleId = currentRole.getRoleId();
            this.roleCode = currentRole.getRoleCode();
            this.roleName = currentRole.getRoleName();
        }
        if (roles != null) {
            this.roles = roles;
        }
    }
}