package com.rootbridge.zhixiang.userpermissions.entity;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class LoginResponse {

    private String accessToken;
    private Long userId;
    private String username;
    private String nickname;

    public LoginResponse(String accessToken, Long userId, String username, String nickname) {
        this.accessToken = accessToken;
        this.userId = userId;
        this.username = username;
        this.nickname = nickname;
    }
}