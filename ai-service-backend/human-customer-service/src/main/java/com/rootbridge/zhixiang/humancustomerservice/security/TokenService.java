package com.rootbridge.zhixiang.humancustomerservice.security;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 校验 WebSocket 握手携带的访问令牌：验签 + 过期校验 + 与网关一致的 Redis 会话校验（jwt:session:{jti}）。
 */
@Component
public class TokenService {

    private static final String SESSION_KEY_PREFIX = "jwt:session:";

    private final String secret;
    private final StringRedisTemplate redis;

    public TokenService(@Value("${jwt.secret}") String secret, StringRedisTemplate redis) {
        this.secret = secret;
        this.redis = redis;
    }

    public AuthUser verifyAccessToken(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("缺少访问令牌");
        }
        DecodedJWT jwt;
        try {
            jwt = JWT.require(Algorithm.HMAC256(secret)).build().verify(token.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("登录凭证无效或已过期");
        }
        if (!"access".equals(jwt.getClaim("type").asString())) {
            throw new IllegalArgumentException("登录凭证类型无效");
        }
        String jti = jwt.getId();
        if (jti == null || jti.isBlank()) {
            throw new IllegalArgumentException("登录凭证无效");
        }
        Boolean exists;
        try {
            exists = redis.hasKey(SESSION_KEY_PREFIX + jti);
        } catch (Exception e) {
            throw new IllegalStateException("认证服务暂不可用，请稍后重试");
        }
        if (!Boolean.TRUE.equals(exists)) {
            throw new IllegalArgumentException("登录状态已失效，请重新登录");
        }
        long userId;
        try {
            userId = Long.parseLong(jwt.getSubject());
        } catch (Exception e) {
            throw new IllegalArgumentException("登录凭证无效");
        }
        String username = jwt.getClaim("username").asString();
        if (username == null || username.isBlank()) {
            username = "用户" + userId;
        }
        Long roleId = null;
        String roleCode = null;
        try {
            roleId = jwt.getClaim("roleId").asLong();
            roleCode = jwt.getClaim("roleCode").asString();
        } catch (Exception ignored) {
            // 旧 token 未携带角色：按无角色处理（由权限服务按用户全部角色兼容判断）
        }
        return new AuthUser(userId, username, roleId, roleCode);
    }

    /** 令牌解析结果：roleId/roleCode 为登录或 switch-role 时选定的进入系统角色 */
    public record AuthUser(long userId, String username, Long roleId, String roleCode) {
    }
}
