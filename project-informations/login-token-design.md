# AI 客户平台 — 登录 Token 模块设计方案

> 版本：v1.0
> 适用范围：`ai-service-backend` 多模块微服务（Spring Boot 3.5.16 + Spring Cloud 2025.0.3 + Gateway 4.3.5 + MyBatis 3.0.5 + JDK 21）
> 状态：设计方案，尚未实施

---

## 目录

1. [设计目标与范围](#1-设计目标与范围)
2. [项目现状盘点](#2-项目现状盘点)
3. [技术选型与总体架构](#3-技术选型与总体架构)
4. [第一阶段：基础 JWT 登录与网关鉴权](#4-第一阶段基础-jwt-登录与网关鉴权)
5. [第二阶段：实施步骤与联调验证](#5-第二阶段实施步骤与联调验证)
6. [第三阶段：完整能力演进](#6-第三阶段完整能力演进)
   - [6.1 退出登录与 Token 主动失效](#61-退出登录与-token-主动失效)
   - [6.2 Token 刷新与双 Token 机制](#62-token-刷新与双-token-机制)
   - [6.3 基于 RBAC 的细粒度权限控制](#63-基于-rbac-的细粒度权限控制)
7. [完整演进路线与阶段划分](#7-完整演进路线与阶段划分)
8. [安全清单与常见坑](#8-安全清单与常见坑)
9. [附录：配置项速查与依赖清单](#9-附录配置项速查与依赖清单)

---

## 1. 设计目标与范围

### 1.1 目标

为 AI 客户平台引入统一的登录态管理，实现：

| 目标 | 说明 |
|---|---|
| 统一认证 | 用户登录一次，全平台微服务共享身份，无需各服务重复登录 |
| 网关统一鉴权 | 鉴权集中在 `service-gateway`，下游业务服务只信任网关心跳头 |
| 无状态可扩展 | 以 JWT 为主，服务实例可任意水平扩容，不依赖 Session 粘滞 |
| 可主动失效 | 支持退出登录、密码修改、账号禁用后的 Token 即时作废 |
| 平滑续期 | 支持 Access Token 过期后自动刷新，避免频繁重新登录 |
| 细粒度授权 | 复用已有 RBAC 五表，支持接口/菜单级权限校验 |

### 1.2 职责边界

| 服务 | 职责 |
|---|---|
| `user-permissions` (8010) | 登录校验、签发 Token、注销、刷新、加载用户权限 |
| `service-gateway` (9080) | 白名单放行、JWT 签名/过期校验、黑名单校验、透传用户身份、粗粒度路由级鉴权 |
| `ai-service` 等业务服务 | 通过 `X-User-Id` 识别用户，做业务级与细粒度权限校验 |

---

## 2. 项目现状盘点

以下均基于当前项目文件与 Docker 环境实测：

| 组件 | 现状 | 结论 |
|---|---|---|
| 父 pom `dependencyManagement` | 已声明 `com.auth0:java-jwt:4.5.0` | ✅ 无需再选库 |
| `user-permissions/pom.xml` | 已引入 `java-jwt`、`spring-security-crypto` | ✅ 可直接签发 JWT 与 BCrypt 校验 |
| `service-gateway/pom.xml` | 仅 `spring-cloud-starter-gateway`（WebFlux） | ❌ 缺 `java-jwt` |
| `UserInfo.java` | 已补 `@RestController`，路径 `/user_into/login` | ✅ |
| `ReturnInformation` | `data` 字段为 `Object`，`of(Integer, Object, String)` | ✅ 可直接承载 `LoginResponse` |
| `application.yaml` (8010) | 数据源 `localhost:3308/ai_customer_service`，`mapper-locations` 已配 | ✅ |
| 网关路由 | `Path=/user-serv/**` + `StripPrefix=1`，端口 9080 | ✅ |
| `sys_user` 表 | 15 字段，含 `password_hash`、`status`、`is_deleted`，当前 0 条数据 | ⚠️ 需插测试用户 |
| `sys_permission` 表 | 含 `perm_code`、`path`、`type`、`status` | ✅ 可支撑细粒度权限 |
| Redis 环境 | `zhixiang-redis` 运行于 `localhost:6379`（Redis 7） | ✅ 第三阶段的黑名单/刷新/权限缓存可直接复用 |

### 2.1 必须先修复的前置阻塞项

在进入 Token 开发前，有两处遗留缺陷会让登录永远拿不到 Token：

1. **`SysUserMapper.xml` 第 136 行查错列**：当前是
   
   ```xml
   where id = #{username,jdbcType=VARCHAR}
   ```
   `id` 是 `BIGINT`，传 String 用户名进去会导致查询恒为空，登录永远返回"查询为空"。应改为：
   ```xml
   where username = #{username,jdbcType=VARCHAR}
   ```
   另：该自定义 SQL 写在 `@mbg.generated` 文件内，`generatorConfig.xml` 为 `overwrite=true`，重新生成会被覆盖。建议迁到独立的 `SysUserMapperCustom.xml`，或改用生成器现成的 `selectByExample` + `andUsernameEqualTo(username)`。
   
2. **`sys_user` 表无数据**：需插入一条 `password_hash` 为 BCrypt 哈希的测试用户：
   
   ```java
   // 生成 "123456" 的哈希：new BCryptPasswordEncoder().encode("123456")
   ```
   再执行：
   ```sql
   INSERT INTO sys_user (id, username, password_hash, status, is_deleted)
   VALUES (1, 'admin', '$2a$10$<用上面代码生成的哈希>', 0, 0);
   ```
   登录时还应校验 `status = 0` 与 `is_deleted = 0`，禁用或删除的账号不得签发 Token。

---

## 3. 技术选型与总体架构

### 3.1 选型结论

| 维度 | 选择 | 理由 |
|---|---|---|
| Token 格式 | **JWT**（`com.auth0:java-jwt:4.5.0`） | 项目已引入；无状态、跨服务自包含；签名防篡改 |
| 签名算法 | **HMAC-SHA256**（`Algorithm.HMAC256`） | 对称密钥，两侧共享同一 secret，实现简单、性能高 |
| 鉴权位置 | **网关统一鉴权** | 一次校验、全链路生效，下游不重复解析 |
| 身份透传 | **请求头 `X-User-Id` / `X-Username`** | 网关覆写，防止客户端伪造 |
| 主动失效 | **Redis 黑名单（按 `jti`）** | 环境已有 Redis，只存注销/踢出的 Token，开销极低 |
| 续期 | **Access + Refresh 双 Token** | Access 短效（2h）、Refresh 长效（7d）且可轮换撤销 |
| 授权 | **RBAC `perm_code` + 缓存** | 复用已有五表，网关粗粒度、下游细粒度 |

对比说明：若采用 Session + Redis，需要维护 Session 生命周期且要求前端携带 Cookie，跨端（App/小程序）不友好；纯无状态 JWT 的短板是无法主动失效，本方案通过 Redis 黑名单 + 短效 Access Token 补齐。

### 3.2 完整鉴权链路

```mermaid
sequenceDiagram
    participant C as 前端
    participant G as service-gateway (9080)
    participant U as user-permissions (8010)
    participant R as Redis (6379)
    participant B as 业务服务

    Note over C,U: 阶段一：登录签发
    C->>G: POST /user-serv/user_into/login
    G->>G: 白名单放行
    G->>U: StripPrefix=1 → /user_into/login
    U->>U: 查用户 + BCrypt 校验
    U->>U: 签发 Access Token + Refresh Token
    U->>R: 保存 Refresh Token (7d)
    U-->>C: {code:200, data:{accessToken, refreshToken, user}}

    Note over C,B: 阶段二：携带 Token 访问
    C->>G: 业务请求 + Authorization: Bearer <accessToken>
    G->>G: 校验签名 / exp / 白名单
    G->>R: 查 jti 是否在黑名单
    alt 校验通过
        G->>B: 覆写 X-User-Id / X-Username 后转发
        B-->>C: 业务响应
    else 校验失败
        G-->>C: 401 未登录或令牌无效
    end

    Note over C,R: 阶段三：刷新与注销
    C->>G: POST /user-serv/user_into/refresh
    G->>U: 转发刷新请求
    U->>R: 校验 Refresh Token 并轮换
    U-->>C: 新的 Access + Refresh Token
    C->>G: POST /user-serv/user_into/logout
    G->>U: 转发注销
    U->>R: Access jti 入黑名单 + 删除 Refresh
```

---

## 4. 第一阶段：基础 JWT 登录与网关鉴权

### 4.1 文件清单

| 模块 | 文件 | 动作 | 职责 |
|---|---|---|---|
| `service-gateway` | `pom.xml` | 修改 | 增加 `java-jwt` 依赖 |
| `service-gateway` | `application.yaml` | 修改 | 增加 `jwt.*` 配置 |
| `service-gateway` | `filter/AuthGlobalFilter.java` | 新增 | 全局鉴权、白名单、401、身份透传 |
| `user-permissions` | `application.yaml` | 修改 | 增加同款 `jwt.*` 配置 |
| `user-permissions` | `util/JwtUtil.java` | 新增 | 签发与解析 Token |
| `user-permissions` | `dto/LoginResponse.java` | 新增 | 登录返回体（脱敏） |
| `user-permissions` | `service/impl/UserInfoServiceImpl.java` | 修改 | 登录成功后签发 Token |

### 4.2 依赖调整

`service-gateway/pom.xml` 的 `<dependencies>` 中追加（版本由父 pom 的 `dependencyManagement` 统一管理，**不要写 `<version>`**）：

```xml
<dependency>
    <groupId>com.auth0</groupId>
    <artifactId>java-jwt</artifactId>
</dependency>
```

### 4.3 配置（两个模块的 `application.yaml` 必须一致）

```yaml
jwt:
  secret: ${JWT_SECRET:dev-only-change-me-please-32chars}
  expiration: 7200000      # Access Token 有效期 2 小时（毫秒）
  header: Authorization
  prefix: "Bearer "
```

> 生产环境必须通过环境变量 `JWT_SECRET` 注入至少 32 位随机字符串，且两个模块的密钥完全相同，否则网关校验会全部失败。

### 4.4 `JwtUtil`（user-permissions）

```java
package com.rootbridge.zhixiang.userpermissions.util;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.UUID;

@Component
public class JwtUtil {

    @Value("${jwt.secret}") private String secret;
    @Value("${jwt.expiration}") private long expiration;

    public Algorithm algorithm() {
        return Algorithm.HMAC256(secret);
    }

    /** 签发 Access Token，jti 用于后续注销黑名单 */
    public String createToken(Long userId, String username) {
        Date now = new Date();
        return JWT.create()
                .withSubject(String.valueOf(userId))
                .withClaim("username", username)
                .withClaim("type", "access")
                .withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now)
                .withExpiresAt(new Date(now.getTime() + expiration))
                .sign(algorithm());
    }

    /** 校验签名与过期，失败抛 JWTVerificationException */
    public DecodedJWT verify(String token) {
        return JWT.require(algorithm()).build().verify(token);
    }
}
```

### 4.5 `LoginResponse`（脱敏返回体）

```java
package com.rootbridge.zhixiang.userpermissions.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class LoginResponse {
    private String accessToken;
    private Long userId;
    private String username;
    private String nickname;
}
```

> `ReturnInformation.data` 已是 `Object`，直接放 `LoginResponse` 即可，无需改动 `ReturnInformation`。**绝不能把 `SysUser` 整体返回**，否则 `password_hash` 会泄露到前端。

### 4.6 登录方法改造

在 `UserInfoServiceImpl` 注入 `JwtUtil`：

```java
@Autowired
private JwtUtil jwtUtil;

@Override
public ReturnInformation Login(String username, String password) {
    if (StringUtils.isEmpty(username)) return ReturnInformation.of(400, null, "用户名不能为空");
    if (StringUtils.isEmpty(password)) return ReturnInformation.of(400, null, "密码不能为空");

    SysUser user = sysUserMapper.selectByUserName(username);
    if (user == null) return ReturnInformation.of(404, null, "用户不存在");
    if (!Integer.valueOf(0).equals(user.getStatus()) || !Integer.valueOf(0).equals(user.getIsDeleted())) {
        return ReturnInformation.of(403, null, "账号已禁用");
    }

    BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    if (!encoder.matches(password, user.getPasswordHash())) {
        return ReturnInformation.of(401, null, "用户名或密码错误");
    }

    String accessToken = jwtUtil.createToken(user.getId(), user.getUsername());
    LoginResponse resp = new LoginResponse(accessToken, user.getId(), user.getUsername(), user.getNickname());
    return ReturnInformation.of(200, resp, "登录成功");
}
```

### 4.7 `AuthGlobalFilter`（service-gateway）

```java
package com.rootbridge.zhixiang.servicegateway.filter;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)   // 早于 StripPrefix=1 执行
public class AuthGlobalFilter implements WebFilter {

    @Value("${jwt.secret}") private String secret;
    @Value("${jwt.header}") private String header;
    @Value("${jwt.prefix}") private String prefix;

    private static final List<String> WHITE_LIST = List.of(
            "/user-serv/user_into/login",
            "/user-serv/user_into/register",
            "/user-serv/user_into/refresh",
            "/user-serv/hello"
    );

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();
        String method = exchange.getRequest().getMethod().name();
        if ("OPTIONS".equals(method) || WHITE_LIST.contains(path)) {
            return chain.filter(exchange);
        }

        String auth = exchange.getRequest().getHeaders().getFirst(header);
        if (auth == null || !auth.startsWith(prefix)) {
            return unauthorized(exchange);
        }

        try {
            DecodedJWT jwt = JWT.require(Algorithm.HMAC256(secret))
                    .build()
                    .verify(auth.substring(prefix.length()));
            if (!"access".equals(jwt.getClaim("type").asString())) {
                return unauthorized(exchange);
            }
            // header() 是覆写而非追加，可防止客户端伪造 X-User-Id
            ServerHttpRequest req = exchange.getRequest().mutate()
                    .header("X-User-Id", jwt.getSubject())
                    .header("X-Username", jwt.getClaim("username").asString())
                    .header("X-Jti", jwt.getId())
                    .build();
            return chain.filter(exchange.mutate().request(req).build());
        } catch (JWTVerificationException e) {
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
```

> **三个关键点**
> 1. Gateway 的全局过滤器实现 `WebFilter`（或 `GlobalFilter`）而非 servlet `Filter`，必须使用 `ServerWebExchange` 响应式 API，返回 `Mono<Void>`。
> 2. `@Order(Ordered.HIGHEST_PRECEDENCE + 100)` 保证在 `StripPrefix=1`（order 0）**之前**执行，此时路径仍为 `/user-serv/user_into/login`，白名单按原始路径匹配。若顺序错了，路径已被裁成 `/user_into/login`，白名单会全部失效。
> 3. `ServerHttpRequest.mutate().header(...)` 是覆写语义，能覆盖客户端自带的同名伪造头；若用 `.headers(h -> h.add(...))` 则会追加，存在越权风险。

---

## 5. 第二阶段：实施步骤与联调验证

### 5.1 操作顺序

1. **修前置项**：改 `SysUserMapper.xml` 的 `where id` → `where username`；插入带 BCrypt 哈希的测试用户。
2. **加依赖**：`service-gateway/pom.xml` 加 `java-jwt`，IDEA 执行 Reload All Maven Projects。
3. **加配置**：两个模块的 `application.yaml` 各加 `jwt.*`，确认 secret 一致。
4. **写签发端**：`JwtUtil`、`LoginResponse`，改造 `UserInfoServiceImpl.Login()`。
5. **写校验端**：`AuthGlobalFilter`，配置白名单。
6. **重启服务**：先停掉旧的 8010/9080 进程（避免端口冲突），再依次启动 `user-permissions`、`service-gateway`。
7. **联调验证**（见 5.2）。

### 5.2 验证清单

```bash
# 1. 登录拿 Token（表单传参，对应 @RequestParam）
curl -X POST "http://localhost:9080/user-serv/user_into/login" \
  -d "username=admin&password=123456"
  
curl -X POST "http://localhost:9080/user-serv/user_into/login" \
  -d "username=15023427877&password=123456"
# 2. 带 Token 访问受保护接口（应正常转发）
curl -H "Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIyMTM1MzQ5MjcyNTUwNTU1NjQ4IiwidXNlcm5hbWUiOiIxNTAyMzQyNzg3NyIsInR5cGUiOiJhY2Nlc3MiLCJqdGkiOiJmNmMzZmUzMi0yNDVhLTRjNzktOGNiNS1kOGMwNzdhZmY0MzIiLCJpYXQiOjE3OTc5ODc3NTQsImV4cCI6MTc5Nzk5NDk1NH0.G_VOm-fEN9cPWvsrzPt6ZctfdtekqUIYjkZVLsrcVU4" \
  "http://localhost:9080/user-serv/hello"
  
 curl -H "Authorization: Bearer <上一步返回的 accessToken>" \
  "http://localhost:9080/user-serv/hello"

# 3. 不带 Token（应返回 401）
curl -i "http://localhost:9080/user-serv/hello"

# 4. 带伪造/过期 Token（应返回 401）
curl -i -H "Authorization: Bearer fake.token.value" \
  "http://localhost:9080/user-serv/hello"
```

| 验证项 | 预期 |
|---|---|
| 登录成功 | `code=200`，`data.accessToken` 为三段式 JWT，`data` 中不含 `passwordHash` |
| 错误密码 | `code=401`，无 Token |
| 带 Token 访问 | 网关放行，下游能从 `X-User-Id` 读到用户 ID |
| 无 Token / 错 Token / 过期 Token | 网关直接返回 HTTP 401，请求不到达下游 |
| 白名单接口 | 无 Token 也可访问 |

---

## 6. 第三阶段：完整能力演进

> 本阶段对应"退出登录/主动失效"、"Token 刷新"、"细粒度权限"三项完整能力，直接复用环境中已运行的 `zhixiang-redis`（`localhost:6379`）。

### 6.1 退出登录与 Token 主动失效

#### 6.1.1 为什么需要

JWT 无状态，签发后在 `exp` 之前始终有效。以下场景必须能即时作废：

- 用户点击退出登录
- 管理员禁用账号 / 修改密码 / 强制下线
- Token 疑似泄露

#### 6.1.2 方案：Redis 黑名单 + `jti`

Access Token 签发时带上唯一 `jti`（见 4.4 的 `JwtUtil`）。注销时把 `jti` 写入 Redis，TTL 设为 Token 剩余有效期，到期自动清理，不占内存。

| Redis Key | 类型 | TTL | 说明 |
|---|---|---|---|
| `jwt:blacklist:{jti}` | String | Token 剩余秒数 | 已作废的 Access Token |

**网关过滤器增加黑名单校验**（在 `AuthGlobalFilter.verify()` 之后插入）：

```java
@Autowired
private ReactiveStringRedisTemplate reactiveRedis;   // 网关用响应式客户端，不阻塞 Netty

private Mono<Void> checkBlacklist(String jti, DecodedJWT jwt,
                                  ServerWebExchange exchange, WebFilterChain chain) {
    long ttl = jwt.getExpiresAt().getTime() - System.currentTimeMillis();
    if (ttl <= 0) return unauthorized(exchange);
    return reactiveRedis.hasKey("jwt:blacklist:" + jti)
            .flatMap(exists -> Boolean.TRUE.equals(exists) ? unauthorized(exchange) : chain.filter(exchange));
}
```

> 若网关使用阻塞式 `StringRedisTemplate`，必须包在 `Mono.fromCallable(...).subscribeOn(Schedulers.boundedElastic())` 中，避免阻塞 Netty 事件循环；推荐直接用 `ReactiveStringRedisTemplate`。

**注销接口**（`user-permissions`，MVC 栈可用阻塞式 `StringRedisTemplate`）：

```java
@PostMapping("/logout")
public ReturnInformation logout(@RequestHeader("Authorization") String authHeader) {
    String token = authHeader.substring(7);                 // 去掉 "Bearer "
    DecodedJWT jwt = jwtUtil.verify(token);                 // 从 token 拿 jti 与 exp
    long ttl = jwt.getExpiresAt().getTime() - System.currentTimeMillis();
    if (ttl > 0) {
        redisTemplate.opsForValue().set("jwt:blacklist:" + jwt.getId(), "1", ttl, TimeUnit.SECONDS);
    }
    return ReturnInformation.of(200, null, "退出成功");
}
```

前端退出时**必须同时清除本地存储的 Access/Refresh Token**，否则下次请求仍会被黑名单拦为 401（这符合预期）。

#### 6.1.3 账号级失效（更强）

若要"一键踢出某用户的所有设备"，在用户表加 `token_version` 字段，签发时写入 claim `ver`，网关校验时与 Redis 中的 `jwt:ver:{userId}` 比对；禁用账号时递增版本号即可让所有旧 Token 立即失效，无需遍历黑名单。

---

### 6.2 Token 刷新与双 Token 机制

#### 6.2.1 设计

| Token | 有效期 | 存储 | 用途 |
|---|---|---|---|
| Access Token | 2 小时 | 前端内存 / localStorage | 每次请求携带，网关校验 |
| Refresh Token | 7 天 | Redis（服务端可控） | 仅用于换取新的 Access Token |

| Redis Key | 类型 | TTL | 说明 |
|---|---|---|---|
| `jwt:refresh:{userId}:{jti}` | String（存设备标识） | 7 天 | 有效 Refresh Token 记录 |

#### 6.2.2 签发 Refresh Token

在 `JwtUtil` 增加：

```java
public String createRefreshToken(Long userId, String username) {
    Date now = new Date();
    return JWT.create()
            .withSubject(String.valueOf(userId))
            .withClaim("username", username)
            .withClaim("type", "refresh")
            .withJWTId(UUID.randomUUID().toString())
            .withIssuedAt(now)
            .withExpiresAt(new Date(now.getTime() + 604800000L)) // 7 天
            .sign(algorithm());
}
```

登录成功后同时签发两个 Token，并把 Refresh Token 的 `jti` 写入 Redis；`LoginResponse` 增加 `refreshToken` 字段。

#### 6.2.3 刷新接口与轮换（Rotation）

```java
@PostMapping("/refresh")
public ReturnInformation refresh(@RequestBody RefreshRequest req) {
    DecodedJWT jwt;
    try {
        jwt = jwtUtil.verify(req.getRefreshToken());
    } catch (JWTVerificationException e) {
        return ReturnInformation.of(401, null, "刷新令牌无效或已过期");
    }
    if (!"refresh".equals(jwt.getClaim("type").asString())) {
        return ReturnInformation.of(401, null, "令牌类型错误");
    }
    Long userId = Long.valueOf(jwt.getSubject());
    String key = "jwt:refresh:" + userId + ":" + jwt.getId();

    // 轮换：旧 refresh token 用完即删，防止重放
    Boolean removed = redisTemplate.delete(key);
    if (!Boolean.TRUE.equals(removed)) {
        return ReturnInformation.of(401, null, "刷新令牌已被使用，请重新登录");
    }

    String username = jwt.getClaim("username").asString();
    String newAccess = jwtUtil.createToken(userId, username);
    String newRefresh = jwtUtil.createRefreshToken(userId, username);
    String newJti = jwtUtil.verify(newRefresh).getId();
    redisTemplate.opsForValue().set(
            "jwt:refresh:" + userId + ":" + newJti, "1", 7, TimeUnit.DAYS);
    LoginResponse resp = new LoginResponse(newAccess, newRefresh, userId, username, user.getNickname());
    return ReturnInformation.of(200, resp, "刷新成功");
}
```

**要点**：
- 示例中 `user` 为按 `userId` 从 `sys_user` 查出的脱敏对象（用于回填 `nickname`）；若不想在刷新时查库，可把 `nickname` 也写进 Refresh Token 的 claim。
- 刷新接口必须加入网关白名单（见 4.7），因为它携带的是 Refresh Token，不是 Access Token。
- 轮换（用完即删）能防止 Refresh Token 被窃后重复使用；一旦检测到重放，应作废该用户全部 Refresh Token（按 `jwt:refresh:{userId}:*` 批量删除）。
- 前端Interceptor 拦截 401 后自动调用 `/refresh`，成功后重放原请求；刷新也失败才跳转登录页。

---

### 6.3 基于 RBAC 的细粒度权限控制

#### 6.3.1 利用现有五表

| 表 | 用途 |
|---|---|
| `sys_user` | 用户主体 |
| `sys_role` | 角色 |
| `sys_permission` | 权限项，`perm_code` 唯一（如 `user:list`、`order:refund`），`path` 为后端路径，`type` 区分菜单/按钮/接口 |
| `sys_user_role` | 用户-角色多对多 |
| `sys_role_permission` | 角色-权限多对多 |

加载某用户全部权限码的 SQL：

```sql
SELECT DISTINCT p.perm_code
FROM sys_user u
JOIN sys_user_role ur ON ur.user_id = u.id
JOIN sys_role r ON r.id = ur.role_id AND r.status = 0
JOIN sys_role_permission rp ON rp.role_id = r.id
JOIN sys_permission p ON p.id = rp.permission_id AND p.status = 0
WHERE u.id = #{userId};
```

#### 6.3.2 双层校验分工

| 层级 | 校验内容 | 实现方式 |
|---|---|---|
| 网关 | 认证（你是谁）+ 路由级粗粒度 | `AuthGlobalFilter` + 白名单 |
| 业务服务 | 授权（你能做什么） | 注解 + AOP，查 `perm_code` 缓存 |

不建议在网关做细粒度权限：网关是 WebFlux 响应式栈，查库/缓存与业务语义耦合会让网关变重；且权限规则变更频繁，放业务侧更易维护。

#### 6.3.3 权限缓存设计

| Redis Key | 类型 | TTL | 说明 |
|---|---|---|---|
| `jwt:perms:{userId}` | Set | 30 分钟 | 该用户拥有的 `perm_code` 集合 |

首次访问时查上述 SQL 并写入缓存；后续直接 `sismember` 判断。角色或权限变更时，删除受影响的 `jwt:perms:{userId}` 使其重建。

#### 6.3.4 自定义注解 + AOP（业务服务）

```java
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RequirePermission {
    String value();   // 例如 "user:list"
}

@Aspect
@Component
public class PermissionAspect {
    @Autowired private StringRedisTemplate redisTemplate;

    @Around("@annotation(requirePermission)")
    public Object check(ProceedingJoinPoint pjp, RequirePermission requirePermission) throws Throwable {
        Long userId = PermissionContext.getUserId(); // 从拦截器读取 X-User-Id
        String key = "jwt:perms:" + userId;
        Boolean has = redisTemplate.opsForSet().isMember(key, requirePermission.value());
        if (!Boolean.TRUE.equals(has)) {
            throw new AccessDeniedException("无权限：" + requirePermission.value());
        }
        return pjp.proceed();
    }
}
```

控制器使用：

```java
@RequirePermission("user:list")
@GetMapping("/list")
public ReturnInformation list() { ... }
```

配合全局异常处理器把 `AccessDeniedException` 转成 HTTP 403 JSON。菜单级权限则由前端调用 `/user/permissions` 接口拉取 `perm_code` 列表，按码控制按钮/菜单显隐。

---

## 7. 完整演进路线与阶段划分

| 阶段 | 内容 | 产出 | 依赖 |
|---|---|---|---|
| **P0 前置修复** | 修 XML `where` 列、插 BCrypt 测试用户 | 登录接口能返回用户数据 | 无 |
| **P1 基础 Token** | 第 4 节全部内容 | 登录签发 JWT、网关统一校验、身份透传 | P0 |
| **P2 联调验证** | 第 5 节验证清单 | 全链路 200/401 行为符合预期 | P1 |
| **P3 完整能力** | 6.1 注销黑名单 + 6.2 双 Token 刷新 + 6.3 RBAC 细粒度权限 | 可退出、可续期、可授权 | P2 + Redis |
| **P4 加固（可选）** | `token_version` 账号级失效、刷新令牌重放检测、登录失败限流、HTTPS、审计日志 | 生产级安全 | P3 |

建议按 P0 → P1 → P2 → P3 顺序推进，每阶段跑通后再进入下一阶段；一次性全上会带来较多排查变量。

---

## 8. 安全清单与常见坑

| # | 坑 | 说明 / 对策 |
|---|---|---|
| 1 | `secret` 硬编码进代码库 | 用 `${JWT_SECRET}` 环境变量注入，生产至少 32 位随机串，两侧一致 |
| 2 | 返回 `SysUser` 整体 | 必须脱敏，用 `LoginResponse`，禁止泄露 `password_hash` |
| 3 | `@Order` 设错 | 全局过滤器须早于 `StripPrefix=1`，否则白名单路径不匹配，登录本身被 401 |
| 4 | 用 servlet `Filter` 写网关过滤器 | Gateway 是 WebFlux，须用 `WebFilter`/`GlobalFilter` + `ServerWebExchange` |
| 5 | 阻塞调用 Netty 事件循环 | 网关查 Redis 用 `ReactiveStringRedisTemplate`，或 offload 到 `boundedElastic` |
| 6 | `header().add()` 追加伪造头 | 用 `mutate().header(...)` 覆写，防客户端伪造 `X-User-Id` |
| 7 | 刷新接口不在白名单 | `/refresh` 带的是 Refresh Token，须加入白名单单独放行 |
| 8 | Refresh Token 不轮换 | 用完即删，防止重放；检测到重放应作废该用户全部刷新令牌 |
| 9 | 黑名单无 TTL | TTL 设为 Token 剩余有效期，到期自动清理 |
| 10 | 自定义 SQL 写在 MBG 生成文件内 | `overwrite=true` 重跑 generate 会覆盖，迁至独立 Custom XML |
| 11 | 忘记校验 `status`/`is_deleted` | 禁用或删除账号不得签发 Token |
| 12 | 重启前不停旧进程 | 8010/9080 端口冲突，先停旧实例再启动 |

---

## 9. 附录：配置项速查与依赖清单

### 9.1 配置项速查

| 配置项 | 所属模块 | 示例值 | 说明 |
|---|---|---|---|
| `jwt.secret` | 两侧 | `${JWT_SECRET:...}` | HMAC 密钥，两侧必须一致 |
| `jwt.expiration` | 两侧 | `7200000` | Access Token 有效期（毫秒） |
| `jwt.header` | 两侧 | `Authorization` | Token 请求头名 |
| `jwt.prefix` | 两侧 | `"Bearer "` | 头值前缀，含尾部空格 |
| `spring.data.redis.host` | 两侧（P3） | `localhost` | 复用 `zhixiang-redis` |
| `spring.data.redis.port` | 两侧（P3） | `6379` | 同上 |

### 9.2 依赖清单

| 依赖 | 版本 | 管理位置 | 模块 |
|---|---|---|---|
| `com.auth0:java-jwt` | `4.5.0` | 父 pom `dependencyManagement` | `user-permissions`（已有）、`service-gateway`（需增） |
| `org.springframework.security:spring-security-crypto` | Boot 管理 | Spring Boot BOM | `user-permissions`（已有，BCrypt） |
| `org.springframework.boot:spring-boot-starter-data-redis` | Boot 管理 | Spring Boot BOM | P3 阶段两侧新增 |
| `org.springframework.boot:spring-boot-starter-aop` | Boot 管理 | Spring Boot BOM | P3 阶段业务服务新增（`@RequirePermission`） |

### 9.3 相关文件索引

- 数据库表设计：`project-informations/database-table-design/user-table.md`
- 建表 SQL：`project-informations/database-table-design/init.sql`
- 网关路由配置：`ai-service-backend/service-gateway/src/main/resources/application.yaml`
- 登录接口：`ai-service-backend/user-permissions/src/main/java/com/rootbridge/zhixiang/userpermissions/controller/UserInfo.java`
- 登录实现：`ai-service-backend/user-permissions/src/main/java/com/rootbridge/zhixiang/userpermissions/service/impl/UserInfoServiceImpl.java`
