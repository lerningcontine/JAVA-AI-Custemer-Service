package com.rootbridge.zhixiang.servicegateway.filter;


import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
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
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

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
    //  过滤器放过的接口
    private static final List<String> WHITE_LIST = List.of(
        "/user-serv/user_into/login",
        "/user-serv/user_into/register",
        "/user-serv/user_into/refresh"
    );


    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {

        String path = exchange.getRequest().getURI().getPath();
        String method = exchange.getRequest().getMethod().name();
        if("OPTIONS".equals(method) || WHITE_LIST.contains(path))  return chain.filter(exchange);

        String auth = exchange.getRequest().getHeaders().getFirst(header);

        if(auth == null || !auth.startsWith(prefix))  return unauthorized(exchange);

        try{
            DecodedJWT jwt = JWT.require(Algorithm.HMAC256(secret)).build().verify(auth.substring(prefix.length()));

            if(!"access".equals(jwt.getClaim("type").asString())) {
                return unauthorized(exchange);
            }

            String jti = jwt.getId();
            return reactiveRedis.hasKey("jwt:blacklist:" + jti)
                    .defaultIfEmpty(false)
                    .flatMap(blocked -> {
                        if (Boolean.TRUE.equals(blocked)) return unauthorized(exchange); // 判断 blocked 的值是不是 true
                        ServerHttpRequest req = exchange.getRequest().mutate()
                                .header("X-User-Id", jwt.getSubject())
                                .header("X-Username", jwt.getClaim("username").asString())
                                .header("X-Jti", jti)
                                .header("X-Exp", String.valueOf(jwt.getExpiresAt().getTime() / 1000)) // ③ 供下游算 TTL
                                .build();
                        return chain.filter(exchange.mutate().request(req).build());
                    })
                    .onErrorResume(e -> unauthorized(exchange));

//            ServerHttpRequest req = exchange.getRequest().mutate()
//                    .header("X-User-Id", jwt.getSubject())
//                    .header("X-Username", jwt.getClaim("username").asString())
//                    .header("X-Jti", jwt.getId())
//                    .build();
//            return chain.filter(exchange.mutate().request(req).build());

        }

        catch (Exception e){
            return unauthorized(exchange);
        }
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange) {
        ServerHttpResponse response = exchange.getResponse();

        response.setStatusCode(HttpStatus.UNAUTHORIZED);

        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        byte[] body = "{\"code\":401,\"msg\":\"未登录或令牌无效\"}".getBytes(StandardCharsets.UTF_8);


        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

}
