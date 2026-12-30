package com.rootbridge.zhixiang.documenttool.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.rootbridge.zhixiang.documenttool.config.DocumentToolProperties;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

/**
 * 通过 user-permissions 的 /system_front/menus 实时查询用户角色。
 * 角色权限由 RBAC 五表维护，变更后在下次请求立即生效（不做本地缓存）。
 *
 * <p>为避免权限服务偶发抖动导致文档提取请求失败：
 * 1) 为 RestTemplate 设置连接/读取超时，防止请求无限挂起；
 * 2) 首次调用失败时快速重试一次，仍失败才抛出 503。</p>
 */
@Slf4j
@Component
public class AuthzClient {

    private static final int MAX_ATTEMPTS = 2;

    private final DocumentToolProperties properties;
    private final RestTemplate restTemplate;

    public AuthzClient(DocumentToolProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(Math.max(500, properties.getAuth().getConnectTimeoutMs())));
        factory.setReadTimeout(Duration.ofMillis(Math.max(500, properties.getAuth().getReadTimeoutMs())));
        this.restTemplate = new RestTemplate(factory);
    }

    public List<String> getRoles(Long userId) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(userId));
        String url = properties.getAuth().getBaseUrl().replaceAll("/$", "") + "/system_front/menus";

        RestClientException lastError = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                ResponseEntity<JsonNode> response = restTemplate.exchange(
                        url, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
                JsonNode body = response.getBody();
                if (body == null || body.path("code").asInt(-1) != 200) {
                    throw new AuthzUnavailableException("权限服务返回异常：" + (body == null ? "empty" : body.toString()));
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
                return roles;
            } catch (RestClientException e) {
                lastError = e;
                if (attempt < MAX_ATTEMPTS) {
                    log.warn("核验角色失败，准备重试（第 {} 次）：{}", attempt, e.getMessage());
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        log.warn("无法连接权限服务 {} 核验角色：{}", url, lastError == null ? "unknown" : lastError.getMessage());
        throw new AuthzUnavailableException("认证服务暂不可用，请稍后重试", lastError);
    }

    /** 权限服务不可用：503，与网关的认证服务不可用语义一致 */
    public static class AuthzUnavailableException extends RuntimeException {
        public AuthzUnavailableException(String message) {
            super(message);
        }

        public AuthzUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
