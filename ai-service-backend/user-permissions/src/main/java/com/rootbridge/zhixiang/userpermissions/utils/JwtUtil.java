package com.rootbridge.zhixiang.userpermissions.utils;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.UUID;

@Component
public class JwtUtil {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration}")
    private Long expiration;

    private Algorithm algorithm() {
        return Algorithm.HMAC256(secret);
    }

    /** 生成新的 jti，同时作为 Redis 会话键 jwt:session:{jti} */
    public String newJti() {
        return UUID.randomUUID().toString();
    }

    /** 计算本次签发 token 的过期时间 */
    public Date computeExpiry() {
        return new Date(System.currentTimeMillis() + expiration);
    }

    /** 签发 Access Token，jti / 过期时间由调用方传入，便于同步写入 Redis 会话记录；roleId/roleCode 为本次进入系统所选角色 */
    public String createToken(Long userId, String username, Long roleId, String roleCode, String jti, Date expiresAt) {
        Date now = new Date();
        return JWT.create()
                .withSubject(String.valueOf(userId))
                .withClaim("username", username)
                .withClaim("roleId", roleId)
                .withClaim("roleCode", roleCode)
                .withClaim("type", "access")
                .withJWTId(jti)
                .withIssuedAt(now)
                .withExpiresAt(expiresAt)
                .sign(algorithm());
    }

}
