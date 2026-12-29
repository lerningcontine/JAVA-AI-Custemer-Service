package com.rootbridge.zhixiang.servicegateway.filter;


import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class AuthGlobalFilter implements WebFilter {

    @Value("${jwt.prefix}")
    private String prefix;

    @Value("${jwt.header}")
    private  String header;

    @Value("${jwt.secret}")
    private  String secret;

    @Autowired
    private ReactiveStringRedisTemplate reactiveRedis;

    /** 白名单会话键：登录时由 user-permissions 写入，退出/停用/删除/改密/强制下线时删除 */
    private static final String SESSION_KEY_PREFIX = "jwt:session:";

    //  过滤器放过的接口
    private static final List<String> WHITE_LIST = List.of(
        "/user-serv/user_into/login",
        "/user-serv/user_into/register",
        "/user-serv/user_into/public-key"
    );


    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {

        String path = exchange.getRequest().getURI().getPath();
        String method = exchange.getRequest().getMethod().name();
        if("OPTIONS".equals(method) || WHITE_LIST.contains(path))  return chain.filter(exchange);

        String auth = exchange.getRequest().getHeaders().getFirst(header);

        if(auth == null || !auth.startsWith(prefix))  return unauthorized(exchange, "MISSING_TOKEN");

        DecodedJWT jwt;
        try{
            jwt = JWT.require(Algorithm.HMAC256(secret)).build().verify(auth.substring(prefix.length()));

            if(!"access".equals(jwt.getClaim("type").asString())) {
                return unauthorized(exchange, "INVALID_TOKEN");
            }
        } catch (Exception e){
            return unauthorized(exchange, "INVALID_TOKEN");
        }

        String jti = jwt.getId();
        if (jti == null || jti.isBlank()) {
            return unauthorized(exchange, "INVALID_TOKEN");
        }

        // 进入系统的所选角色（登录 / switch-role 时写入 token claim；旧 token 可能没有）
        Long roleId = null;
        String roleCode = null;
        try {
            roleId = jwt.getClaim("roleId").asLong();
            roleCode = jwt.getClaim("roleCode").asString();
        } catch (Exception ignored) {
            // claim 缺失或格式异常按无角色处理
        }
        ServerHttpRequest.Builder reqBuilder = exchange.getRequest().mutate()
                .header("X-User-Id", jwt.getSubject())
                .header("X-Username", jwt.getClaim("username").asString())
                .header("X-Jti", jti)
                .header("X-Exp", String.valueOf(jwt.getExpiresAt().getTime() / 1000)); // ③ 供下游算 TTL
        if (roleId != null && roleCode != null) {
            reqBuilder.header("X-Role-Id", String.valueOf(roleId))
                    .header("X-Role-Code", roleCode);
        } else {
            // 旧 token 无角色：移除客户端可能伪造的角色头，下游按合并全部角色兼容处理
            reqBuilder.headers(h -> {
                h.remove("X-Role-Id");
                h.remove("X-Role-Code");
            });
        }
        ServerHttpRequest req = reqBuilder.build();

        // 白名单会话校验：只有会话仍存在才放行；会话被删除（退出/停用/删除/改密/强制下线）→ 401
        // Redis 访问异常单独包装成 503，不把下游业务异常误判成 token 无效
        Mono<Boolean> sessionExists = reactiveRedis.hasKey(SESSION_KEY_PREFIX + jti)
                .defaultIfEmpty(false)
                .onErrorMap(e -> new AuthStoreUnavailableException(e));

        return sessionExists
                .flatMap(exists -> {
                    if (!Boolean.TRUE.equals(exists)) {
                        return unauthorized(exchange, "SESSION_EXPIRED");
                    }
                    return chain.filter(exchange.mutate().request(req).build());
                })
                .onErrorResume(AuthStoreUnavailableException.class, e -> serviceUnavailable(exchange));
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange, String reason) {
        ServerHttpResponse response = exchange.getResponse();

        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().set("X-Auth-Reason", reason);

        String msg = switch (reason) {
            case "MISSING_TOKEN" -> "未登录，请先登录";
            case "INVALID_TOKEN" -> "登录凭证无效，请重新登录";
            case "SESSION_EXPIRED" -> "登录状态已失效，请重新登录";
            default -> "请重新登录";
        };

        byte[] body = ("{\"code\":401,\"msg\":\"" + msg + "\"}").getBytes(StandardCharsets.UTF_8);

        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    private Mono<Void> serviceUnavailable(ServerWebExchange exchange) {
        ServerHttpResponse response = exchange.getResponse();

        response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        byte[] body = "{\"code\":503,\"msg\":\"认证服务暂不可用，请稍后重试\"}".getBytes(StandardCharsets.UTF_8);

        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    /** 仅用于标记 Redis 会话校验异常，避免与下游服务异常混淆 */
    private static class AuthStoreUnavailableException extends RuntimeException {
        AuthStoreUnavailableException(Throwable cause) {
            super(cause);
        }
    }

}
