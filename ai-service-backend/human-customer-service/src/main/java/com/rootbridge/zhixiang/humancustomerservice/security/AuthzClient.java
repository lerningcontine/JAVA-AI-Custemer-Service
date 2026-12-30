package com.rootbridge.zhixiang.humancustomerservice.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.rootbridge.zhixiang.humancustomerservice.config.HumanProperties;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 通过 user-permissions 的 /system_front/menus 查询当前所选角色（短缓存 30s，失败熔断 15s）。
 * 一个账号可拥有多个角色，登录/切换角色后 token 携带 roleId，这里按该 roleId 传入 X-Role-Id 查询，
 * 使客服身份与权限只取决于当前进入系统的角色；roleId 为空时（旧 token）按用户全部角色兼容判断。
 */
@Component
public class AuthzClient {

    private static final long UNAVAILABLE_BACKOFF_MS = 15_000L;
    private static final long CACHE_TTL_MS = 30_000L;

    private final HumanProperties properties;
    private final RestTemplate restTemplate;
    private final Map<String, CachedRoles> cache = new ConcurrentHashMap<>();
    private volatile long unavailableUntil = 0L;

    public AuthzClient(HumanProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(2000));
        factory.setReadTimeout(Duration.ofMillis(3000));
        this.restTemplate = new RestTemplate(factory);
    }

    public List<String> getRoles(Long userId) {
        return getRoles(userId, null);
    }

    public List<String> getRoles(Long userId, Long roleId) {
        if (userId == null) {
            return List.of();
        }
        String cacheKey = userId + ":" + (roleId == null ? "" : roleId);
        CachedRoles cached = cache.get(cacheKey);
        if (cached != null && cached.expireAt() > System.currentTimeMillis()) {
            return cached.roles();
        }
        if (System.currentTimeMillis() < unavailableUntil) {
            throw new AuthzUnavailableException("认证服务暂不可用，请稍后重试");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(userId));
        if (roleId != null) {
            headers.set("X-Role-Id", String.valueOf(roleId));
        }
        String url = properties.getAuthzBaseUrl().replaceAll("/$", "") + "/system_front/menus";
        try {
            ResponseEntity<JsonNode> response = restTemplate.exchange(
                    url, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            JsonNode body = response.getBody();
            if (body == null || body.path("code").asInt(-1) != 200) {
                throw new AuthzUnavailableException("权限服务返回异常");
            }
            List<String> roles = new ArrayList<>();
            JsonNode roleNodes = body.path("data").path("roles");
            if (roleNodes.isArray()) {
                roleNodes.forEach(node -> {
                    if (node.isTextual()) {
                        roles.add(node.asText());
                    }
                });
            }
            cache.put(cacheKey, new CachedRoles(roles, System.currentTimeMillis() + CACHE_TTL_MS));
            unavailableUntil = 0L;
            return roles;
        } catch (RestClientException e) {
            unavailableUntil = System.currentTimeMillis() + UNAVAILABLE_BACKOFF_MS;
            throw new AuthzUnavailableException("认证服务暂不可用，请稍后重试", e);
        }
    }

    public boolean isAgent(Long userId) {
        return isAgent(userId, null);
    }

    public boolean isAgent(Long userId, Long roleId) {
        List<String> roles;
        try {
            roles = getRoles(userId, roleId);
        } catch (AuthzUnavailableException e) {
            return false;
        }
        return roles.stream().anyMatch(properties.getAgentRoles()::contains);
    }

    public boolean isAdmin(Long userId) {
        return isAdmin(userId, null);
    }

    public boolean isAdmin(Long userId, Long roleId) {
        try {
            return getRoles(userId, roleId).contains("ROLE_ADMIN");
        } catch (AuthzUnavailableException e) {
            return false;
        }
    }

    public void invalidate(Long userId) {
        if (userId != null) {
            String prefix = userId + ":";
            cache.keySet().removeIf(k -> k.equals(prefix) || k.startsWith(prefix));
        }
    }

    private record CachedRoles(List<String> roles, long expireAt) {
    }

    public static class AuthzUnavailableException extends RuntimeException {
        public AuthzUnavailableException(String message) {
            super(message);
        }

        public AuthzUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
