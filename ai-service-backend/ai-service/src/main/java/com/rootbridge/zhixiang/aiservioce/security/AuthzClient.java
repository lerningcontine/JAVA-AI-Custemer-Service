package com.rootbridge.zhixiang.aiservioce.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.vector.DataLevel;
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

/**
 * 通过 user-permissions 的 /system_front/menus 实时查询用户角色与权限，不做本地缓存。
 * 查询带 2s 连接 / 3s 读取超时，失败后 15s 内快速失败（熔断），避免权限服务或数据库抖动时拖慢每次对话。
 * 调用方：AdminRoleFilter。
 * <ul>
 *   <li>内部工具：校验 rag.allowed-roles；</li>
 *   <li>AI 智能客服：按当前所选角色（X-Role-Id，缺省为合并全部角色）校验 {@code ai-chat:view} 权限，
 *       人工客服等未被授予 AI 对话权限的角色调用对话接口返回 403；所选角色同时用于计算可检索密级。</li>
 * </ul>
 */
@Component
public class AuthzClient {

    private static final long UNAVAILABLE_BACKOFF_MS = 15_000L;

    private final RagProperties properties;
    private final RestTemplate restTemplate;
    private volatile long unavailableUntil = 0L;

    public AuthzClient(RagProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(2000));
        factory.setReadTimeout(Duration.ofMillis(3000));
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 用户在所选角色（roleId 为空时合并全部角色）下的角色编码、权限码与可访问文档等级。
     * docLevels 为显式等级集合（L1~L4 的任意子集，如 ["L3","L4"]）；docLevel 为兼容字段（集合中的最高等级）。
     */
    public record UserAuth(List<String> roles, List<String> permissions, String docLevel, List<String> docLevels) {
        public boolean hasPermission(String permCode) {
            return permissions != null && permissions.contains(permCode);
        }
    }

    public List<String> getRoles(Long userId) {
        return getUserAuth(userId, null).roles();
    }

    public List<String> getRoles(Long userId, Long roleId) {
        return getUserAuth(userId, roleId).roles();
    }

    /** 查询用户在指定角色下的角色与权限；/system_front/menus 按所选角色返回 */
    public UserAuth getUserAuth(Long userId, Long roleId) {
        if (System.currentTimeMillis() < unavailableUntil) {
            throw new AuthzUnavailableException("认证服务暂不可用，请稍后重试");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(userId));
        if (roleId != null) {
            headers.set("X-Role-Id", String.valueOf(roleId));
        }
        String url = properties.getAuthBaseUrl().replaceAll("/$", "") + "/system_front/menus";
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
            List<String> permissions = new ArrayList<>();
            JsonNode permNodes = body.path("data").path("permissions");
            if (permNodes.isArray()) {
                permNodes.forEach(node -> {
                    if (node.isTextual()) {
                        permissions.add(node.asText());
                    }
                });
            }
            // 角色可访问文档等级：优先读取显式集合 docLevels；旧版权限服务只返回 docLevel（最高密级）时按层级展开兜底
            List<String> docLevels = new ArrayList<>();
            JsonNode levelNodes = body.path("data").path("docLevels");
            if (levelNodes.isArray()) {
                levelNodes.forEach(node -> {
                    if (node.isTextual()) {
                        String v = node.asText().trim().toUpperCase();
                        if (v.matches("L[1-4]") && !docLevels.contains(v)) {
                            docLevels.add(v);
                        }
                    }
                });
            }
            String docLevel = body.path("data").path("docLevel").asText("").trim().toUpperCase();
            if (!docLevel.matches("L[1-4]")) {
                docLevel = "";
            }
            if (docLevels.isEmpty()) {
                DataLevel legacy = DataLevel.parseOrDefault(docLevel.isEmpty() ? "L4" : docLevel);
                for (DataLevel l : DataLevel.accessibleLevels(legacy)) {
                    docLevels.add(l.name());
                }
            }
            docLevels.sort((a, b) -> Integer.compare(DataLevel.fromStored(a).rank(), DataLevel.fromStored(b).rank()));
            if (docLevel.isEmpty()) {
                docLevel = docLevels.isEmpty() ? "L4" : docLevels.get(0);
            }
            unavailableUntil = 0L;
            return new UserAuth(List.copyOf(roles), List.copyOf(permissions), docLevel, List.copyOf(docLevels));
        } catch (RestClientException e) {
            unavailableUntil = System.currentTimeMillis() + UNAVAILABLE_BACKOFF_MS;
            throw new AuthzUnavailableException("认证服务暂不可用，请稍后重试", e);
        }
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
