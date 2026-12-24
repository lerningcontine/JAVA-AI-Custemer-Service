# AI 客户平台 — 登录 Token 会话管控升级方案（v2）

> 版本：v2.0
> 基于：`login-token-design.md`（v1）及当前已实现的「JWT 签发 + 网关验签 + Redis 黑名单」链路
> 适用范围：`ai-service-backend`（Spring Boot 3.5.16 + Spring Cloud 2025.0.3 + Gateway WebFlux + JDK 21）
> 状态：设计方案，尚未实施

---

## 目录

1. [背景与目标](#1-背景与目标)
2. [与 v1 方案的差异](#2-与-v1-方案的差异)
3. [总体架构与 Redis 数据模型](#3-总体架构与-redis-数据模型)
4. [数据库与 JWT 声明变更](#4-数据库与-jwt-声明变更)
5. [模块一：单点登录（多设备互斥）](#5-模块一单点登录多设备互斥)
6. [模块二：强制下线（单设备 / 全设备 / 管理员）](#6-模块二强制下线单设备--全设备--管理员)
7. [模块三：改密即失效（含禁用、角色变更）](#7-模块三改密即失效含禁用角色变更)
8. [网关鉴权链改造](#8-网关鉴权链改造)
9. [后端改造清单](#9-后端改造清单)
10. [配置项与接口清单](#10-配置项与接口清单)
11. [前端配合](#11-前端配合)
12. [实施步骤与验证清单](#12-实施步骤与验证清单)
13. [风险、边界与降级策略](#13-风险边界与降级策略)
14. [附录：文件清单与 Redis 命令速查](#14-附录文件清单与-redis-命令速查)

---

## 1. 背景与目标

### 1.1 当前实现的能力边界

当前链路已跑通：登录 → `JwtUtil.createToken()` 签发 Access Token（含 `jti`、`sub`、`username`、`type=access`、`iat`、`exp`）→ 前端存 `localStorage['ai-cs-token']` → 网关 `AuthGlobalFilter` 验签 + 查 `jwt:blacklist:{jti}` + 覆写 `X-User-Id / X-Username / X-Jti / X-Exp` → 下游 `logout` 把 `jti` 写入黑名单。

这套「黑名单模式」**登录时不写 Redis**，只能做到「用户主动退出登录」这一件事。它做不到：

| 业务诉求 | 黑名单为什么做不到 |
|---|---|
| 单点登录 / 互斥登录（新登录挤掉旧设备） | 不知道该用户此前签发过哪些 `jti`，无法定位并作废旧 token |
| 强制下线（踢某台设备 / 踢某用户全部设备） | 没有「当前活跃会话清单」，只能等 `exp` 自然过期 |
| 改密码 / 禁用账号 / 调整角色后立即失效 | 已签发的 token 在 `exp` 之前始终有效，无法按用户批量作废 |
| 在线设备查看、异地登录提醒 | 没有任何服务端会话状态 |

### 1.2 本方案目标

在**保留现有 JWT 无状态验签主干**的前提下，于登录时向 Redis 写入「活跃会话 + 用户令牌版本」，补齐上述四项能力：

1. **单点登录**：可配置「单账号最多 N 个同时在线会话」，超限挤掉最早会话；
2. **强制下线**：支持用户踢自己的单台设备、管理员踢指定用户全部设备；
3. **改密即失效**：改密码 / 禁用账号时递增令牌版本，旧 token 全部立即 401；
4. **平滑升级**：兼容现有 `jwt:blacklist:{jti}`，可分阶段上线，不改变前端请求格式。

---

## 2. 与 v1 方案的差异

| 维度 | v1（当前已实现） | v2（本方案） |
|---|---|---|
| 登录时写 Redis | 不写 | **写**：活跃会话 ZSET + 令牌版本缓存 |
| Redis 核心 Key | `jwt:blacklist:{jti}` | `jwt:blacklist:{jti}`（保留）+ `jwt:session:{userId}` + `jwt:ver:{userId}` |
| JWT claims | `sub / username / type / jti / iat / exp` | 新增 `ver`（令牌版本）、可选 `device` |
| 网关校验 | 验签 + 黑名单 | 验签 + 黑名单 + **版本比对 + 会话存在性校验** |
| 主动失效粒度 | 单枚 token（`jti`） | 单枚 token / 单用户全部 token / 账号级版本失效 |
| Redis 不可用时 | 黑名单查不到 → 可能放行 | **fail-closed，全部 401**（见第 13 章） |

> v1 文档 6.1.3 曾提到 `token_version` 思路；v2 把它与「Redis 活跃会话 ZSET」组合成完整可执行方案，并补齐单点登录、强制下线接口与网关响应式校验代码。

---

## 3. 总体架构与 Redis 数据模型

### 3.1 完整链路

```mermaid
sequenceDiagram
    participant C as 前端
    participant G as service-gateway (9080)
    participant U as user-permissions (8010)
    participant R as Redis (6379)
    participant M as MySQL (3308)

    Note over C,M: 登录签发（v2 新增写 Redis）
    C->>G: POST /user-serv/user_into/login
    G->>U: 白名单放行 → /user_into/login
    U->>M: 查用户（含 token_version）+ BCrypt 校验
    U->>U: 签发 JWT（含 ver、jti、exp）
    U->>R: SETNX jwt:ver:{userId} = token_version
    U->>R: ZADD jwt:session:{userId} exp jti（+ 清理过期 + 单点登录淘汰）
    U-->>C: {code:200, data:{accessToken,...}}

    Note over C,R: 每次业务请求（网关校验）
    C->>G: Authorization: Bearer <accessToken>
    G->>G: verify 签名 / exp / type=access
    G->>R: ① EXISTS jwt:blacklist:{jti}
    G->>R: ② GET jwt:ver:{userId} 与 claim ver 比对
    G->>R: ③ ZSCORE jwt:session:{userId} jti
    alt 三项全部通过
        G->>U: 覆写 X-User-Id / X-Username / X-Jti / X-Exp 后转发
    else 任一项失败
        G-->>C: 401 + X-Auth-Reason（KICKED / PASSWORD_CHANGED / SESSION_EXPIRED）
    end

    Note over U,R: 强制下线 / 改密
    U->>R: ZRANGE 取该用户全部 jti → 写黑名单 → DEL 会话 ZSET
    U->>M: token_version = token_version + 1
    U->>R: SET jwt:ver:{userId} = 新版本
```

### 3.2 Redis Key 设计

| Key | 类型 | TTL | Value / Member / Score | 用途 |
|---|---|---|---|---|
| `jwt:blacklist:{jti}` | String | Token 剩余秒数 | `"1"` | 已作废的单枚 token（沿用 v1，退出/被踢时写） |
| `jwt:session:{userId}` | ZSET | 最后写入后 `access.expiration` 秒续期 | member = `jti`，score = `exp`（Unix 秒） | 该用户当前活跃会话清单；按 score 排序即可实现「挤掉最早登录」 |
| `jwt:ver:{userId}` | String | 不设过期（或 30 天，登录时续期） | `token_version` 数字字符串 | 账号级令牌版本，与 JWT 的 `ver` claim 比对 |

**为什么会话用 ZSET 而不是 Set / Hash**：

- `score = exp` 天然支持 `ZREMRANGEBYSCORE key 0 now` 清理过期会话，不依赖每个 key 单独 TTL；
- `ZREMRANGEBYRANK key 0 -(N+1)` 一行命令实现「最多保留 N 个会话，挤掉最早的」；
- `ZSCORE key jti` 是 O(log N)，网关校验极快；
- `ZRANGE key 0 -1` 一次取全用户所有 `jti`，强制下线可批量作废。

**为什么还需要 `jwt:ver:{userId}`**：ZSET 只管「单个会话在不在」，改密/禁用要「该用户此前签发的所有 token 一次性作废」，逐个遍历 ZSET 写黑名单既慢又容易漏；递增版本号后网关比对 `ver` 即可 O(1) 全量失效，且新登录自动带上新版本。

### 3.3 三个 Key 的职责分工（避免重复与冲突）

| 场景 | 写哪个 Key | 网关靠什么拦 |
|---|---|---|
| 用户主动退出 | `jwt:blacklist:{当前jti}` + `ZREM jwt:session:{userId} 当前jti` | 黑名单命中 |
| 单点登录挤掉旧设备 | `jwt:blacklist:{旧jti}` + `ZREM` 旧成员 | 黑名单命中（也可由 ZSCORE 缺失拦住，双保险） |
| 管理员踢全部设备 | 所有 `jti` 写黑名单 + `DEL jwt:session:{userId}` | 黑名单 / ZSCORE 缺失 |
| 改密码 / 禁用账号 | `token_version + 1` + `SET jwt:ver:{userId}` | `ver` 不一致 |
| 正常session过期 | 无需写，`ZREMRANGEBYSCORE` 与网关 `exp` 自然淘汰 | `verify` 的 `exp` 校验 |

> 黑名单与 ZSET 在「单枚注销」上有一定冗余，是有意为之：既保持 v1 代码零破坏，又让所有「被踢」的 token 即使因会话 ZSET 被重建/误删，也不会复活。

---

## 4. 数据库与 JWT 声明变更

### 4.1 `sys_user` 增加版本字段

```sql
ALTER TABLE sys_user
    ADD COLUMN token_version BIGINT NOT NULL DEFAULT 0 COMMENT '令牌版本，改密/禁用时递增' AFTER status,
    ADD COLUMN last_login_at DATETIME NULL COMMENT '最后登录时间' AFTER token_version;
```

> MyBatis MBG 重新生成会覆盖 `SysUser` 实体与 `SysUserMapper.xml`；若不想重跑生成器，可手工在 `SysUser.java` 增加 `tokenVersion` 字段及 getter/setter，并在 `SysUserMapper.xml` 的 `BaseResultMap` 增加 `<result column="token_version" property="tokenVersion" jdbcType="BIGINT"/>`。

### 4.2 `JwtUtil` 增加 `ver` claim

`user-permissions/.../utils/JwtUtil.java`：保留旧重载用于兼容，新增带版本号的签发方法。

```java
@Component
public class JwtUtil {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration}")
    private Long expiration;

    private Algorithm algorithm() {
        return Algorithm.HMAC256(secret);
    }

    /** 兼容 v1 的旧重载 */
    public String createToken(Long userId, String username) {
        return createToken(userId, username, 0L, null);
    }

    /** v2：签发带令牌版本的 Access Token */
    public String createToken(Long userId, String username, Long tokenVersion, String deviceId) {
        Date now = new Date();
        JWTCreator creator = JWT.create()
                .withSubject(String.valueOf(userId))
                .withClaim("username", username)
                .withClaim("type", "access")
                .withClaim("ver", tokenVersion == null ? 0L : tokenVersion)
                .withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now)
                .withExpiresAt(new Date(now.getTime() + expiration));
        if (deviceId != null && !deviceId.isBlank()) {
            creator.withClaim("device", deviceId);
        }
        return creator.sign(algorithm());
    }

    /** 解析（供 logout / 改密 / 踢人接口读取 jti、exp、ver） */
    public DecodedJWT verify(String token) {
        return JWT.require(algorithm()).build().verify(token);
    }

    /** 取剩余有效秒数，供黑名单 TTL 使用 */
    public long remainingSeconds(DecodedJWT jwt) {
        long seconds = (jwt.getExpiresAt().getTime() - System.currentTimeMillis()) / 1000;
        return Math.max(1, seconds);
    }
}
```

### 4.3 网关与业务服务的版本一致性

`jwt.secret`、`jwt.expiration` 两模块配置必须完全一致（现状已一致）。v2 另需在两侧新增 `auth.*` 配置，见第 10 章。

---

## 5. 模块一：单点登录（多设备互斥）

### 5.1 策略

| 配置项 | 含义 | 建议值 |
|---|---|---|
| `auth.sso.enabled` | 是否开启互斥登录 | `true`（后台管理）/ `false`（允许多端） |
| `auth.sso.max-sessions` | 单账号最大同时在线会话数 | `1`（严格单点）或 `2~3`（宽松） |

登录成功后，在 `jwt:session:{userId}` 中 `ZADD exp jti`，然后：

1. `ZREMRANGEBYSCORE key 0 now` 清理已过期成员；
2. 若 `ZCARD key > maxSessions`，按 score 升序（最早登录）取超出部分：
   - `ZRANGE key 0 (count - maxSessions - 1)` 得到待淘汰的旧 `jti`；
   - 为每个旧 `jti` 写 `jwt:blacklist:{旧jti}`，TTL = 对应 `exp - now`（用 `ZSCORE` 取回分数）；
   - `ZREM key 旧jti...`；
3. 最后 `EXPIRE key (expiration/1000 + 60)` 续期整个 ZSET。

### 5.2 关键实现（`SessionService`）

放在 `user-permissions/.../service/impl/SessionServiceImpl.java`（MVC 栈，使用阻塞式 `StringRedisTemplate`）：

```java
@Service
public class SessionServiceImpl implements SessionService {

    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private JwtUtil jwtUtil;

    @Value("${jwt.expiration}") private long expirationMs;
    @Value("${auth.sso.enabled}") private boolean ssoEnabled;
    @Value("${auth.sso.max-sessions}") private int maxSessions;

    public static String sessionKey(Long userId) { return "jwt:session:" + userId; }
    public static String blacklistKey(String jti) { return "jwt:blacklist:" + jti; }
    public static String versionKey(Long userId) { return "jwt:ver:" + userId; }

    /** 登录成功后调用：登记会话 + 单点登录淘汰 */
    public void onLoginSuccess(Long userId, String token) {
        DecodedJWT jwt = jwtUtil.verify(token);
        String jti = jwt.getId();
        long expSeconds = jwt.getExpiresAt().getTime() / 1000;
        long nowSeconds = System.currentTimeMillis() / 1000;
        String key = sessionKey(userId);

        redisTemplate.opsForZSet().add(key, jti, expSeconds);
        redisTemplate.opsForZSet().removeRangeByScore(key, 0, nowSeconds);

        if (ssoEnabled) {
            Long count = redisTemplate.opsForZSet().size(key);
            if (count != null && count > maxSessions) {
                long removeCount = count - maxSessions;
                Set<String> oldJtis = redisTemplate.opsForZSet().range(key, 0, removeCount - 1);
                if (oldJtis != null) {
                    for (String oldJti : oldJtis) {
                        Double oldExp = redisTemplate.opsForZSet().score(key, oldJti);
                        long ttl = oldExp == null ? 1 : (long) (oldExp - nowSeconds);
                        if (ttl > 0) {
                            redisTemplate.opsForValue()
                                    .set(blacklistKey(oldJti), "KICKED_BY_SSO", ttl, TimeUnit.SECONDS);
                        }
                    }
                    redisTemplate.opsForZSet().remove(key, oldJtis.toArray());
                }
            }
        }
        redisTemplate.expire(key, expirationMs / 1000 + 60, TimeUnit.SECONDS);
    }

    /** 写入令牌版本（登录时仅 SETNX，避免覆盖已递增的版本） */
    public void initVersionIfAbsent(Long userId, long dbVersion) {
        redisTemplate.opsForValue().setIfAbsent(versionKey(userId), String.valueOf(dbVersion));
    }
}
```

### 5.3 被挤下线时的前端表现

旧设备下一次请求会被网关 401 拦截，响应头带 `X-Auth-Reason: KICKED`，前端响应拦截器据此提示「账号已在其他设备登录，请重新登录」并清除本地 token（见第 11 章）。

---

## 6. 模块二：强制下线（单设备 / 全设备 / 管理员）

### 6.1 接口设计

均在 `UserInfo.java`（`@RequestMapping("/user_into")`）下新增，**不得加入网关白名单**，依赖网关注入的 `X-User-Id` 识别操作者。

| 接口 | 权限 | 说明 |
|---|---|---|
| `GET /user_into/sessions` | 已登录 | 查询当前用户所有在线会话（`jti`、设备、登录时间、到期时间） |
| `DELETE /user_into/sessions/{jti}` | 已登录且 jti 属于本人 | 踢自己指定的一台设备（含当前设备） |
| `POST /user_into/users/{userId}/kickout` | 管理员（`ROLE_ADMIN`） | 强制踢指定用户全部设备，并**递增 `token_version`** |

### 6.2 单设备下线

```java
@DeleteMapping("/sessions/{jti}")
public ReturnInformation kickDevice(@RequestHeader("X-User-Id") Long currentUserId,
                                    @PathVariable("jti") String jti,
                                    @RequestHeader("X-Jti") String currentJti) {
    Double exp = redisTemplate.opsForZSet().score(SessionServiceImpl.sessionKey(currentUserId), jti);
    if (exp == null) return ReturnInformation.of(404, null, "会话不存在或已过期");

    long ttl = (long) (exp - System.currentTimeMillis() / 1000);
    if (ttl > 0) {
        redisTemplate.opsForValue().set(SessionServiceImpl.blacklistKey(jti), "KICKED_BY_USER",
                ttl, TimeUnit.SECONDS);
    }
    redisTemplate.opsForZSet().remove(SessionServiceImpl.sessionKey(currentUserId), jti);
    return ReturnInformation.of(200, null,
            jti.equals(currentJti) ? "已退出当前设备" : "已下线该设备");
}
```

> 归属校验的关键：只从网关注入的 `X-User-Id` 取归属人，再从**该用户的 ZSET** 里查 `jti` 是否存在。攻击者无法踢别人的设备，因为别人的 `jti` 不在自己的 ZSET 里。

### 6.3 管理员踢全部设备

```java
@PostMapping("/users/{userId}/kickout")
public ReturnInformation kickoutUser(@RequestHeader(value = "X-Roles", required = false) String roles,
                                     @PathVariable("userId") Long targetUserId) {
    if (roles == null || !roles.contains("ROLE_ADMIN")) {
        return ReturnInformation.of(403, null, "无权限操作");
    }
    String sessionKey = SessionServiceImpl.sessionKey(targetUserId);
    long now = System.currentTimeMillis() / 1000;
    Set<String> jtis = redisTemplate.opsForZSet().range(sessionKey, 0, -1);
    if (jtis != null) {
        for (String jti : jtis) {
            Double exp = redisTemplate.opsForZSet().score(sessionKey, jti);
            long ttl = exp == null ? 1 : (long) (exp - now);
            if (ttl > 0) {
                redisTemplate.opsForValue().set(SessionServiceImpl.blacklistKey(jti),
                        "KICKED_BY_ADMIN", ttl, TimeUnit.SECONDS);
            }
        }
    }
    redisTemplate.delete(sessionKey);
    // 同时递增版本，防止残留旧 token 或 Redis 会话丢失后复活
    sysUserMapper.incrementTokenVersion(targetUserId);
    redisTemplate.opsForValue().set(SessionServiceImpl.versionKey(targetUserId),
            String.valueOf(sysUserMapper.selectByPrimaryKey(targetUserId).getTokenVersion()));
    return ReturnInformation.of(200, null, "已强制下线该用户全部设备");
}
```

**Mapper 新增原子递增**（避免并发覆盖）：

```java
@Update("UPDATE sys_user SET token_version = token_version + 1, updated_at = NOW() WHERE id = #{userId}")
int incrementTokenVersion(@Param("userId") Long userId);
```

> 网关需要透传角色头才能做管理员判断：见第 8 章的 `X-Roles` 注入。更严谨的做法是在下游按 RBAC 五表实时查角色，`X-Roles` 仅作快速拦截。

---

## 7. 模块三：改密即失效（含禁用、角色变更）

### 7.1 核心机制：令牌版本 `ver`

1. `sys_user.token_version` 初始为 0；登录时读入并写入 JWT 的 `ver` claim，同时 `SETNX jwt:ver:{userId}`；
2. 改密码 / 禁用账号 / 管理员重置密码时：
   - 数据库执行 `token_version = token_version + 1`（原子 UPDATE）；
   - Redis 执行 `SET jwt:ver:{userId} <新版本>`；
3. 网关对每次请求比对 `jwt.getClaim("ver").asLong()` 与 `jwt:ver:{userId}`：**不相等则 401（`X-Auth-Reason: PASSWORD_CHANGED`）**；
4. 重新登录后签发的新 token 携带新 `ver`，立即恢复可用。

### 7.2 改密码接口示例

```java
@PostMapping("/change-password")
public ReturnInformation changePassword(@RequestHeader("X-User-Id") Long userId,
                                        @RequestParam("oldPassword") String oldPassword,
                                        @RequestParam("newPassword") String newPassword) {
    SysUser user = sysUserMapper.selectByPrimaryKey(userId);
    if (user == null) return ReturnInformation.of(404, null, "用户不存在");
    if (!passwordEncoder.matches(oldPassword, user.getPasswordHash())) {
        return ReturnInformation.of(400, null, "原密码错误");
    }
    if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 20) {
        return ReturnInformation.of(400, null, "新密码长度需为 6~20 位");
    }

    // 1. 更新密码并原子递增版本
    sysUserMapper.updatePasswordAndBumpVersion(
            userId, passwordEncoder.encode(newPassword), new Date());
    long newVersion = sysUserMapper.selectByPrimaryKey(userId).getTokenVersion();

    // 2. 同步到 Redis，使所有旧 token 立即失效
    redisTemplate.opsForValue().set(SessionServiceImpl.versionKey(userId), String.valueOf(newVersion));

    // 3. 清空活跃会话（可选：让在线设备列表同步归零）
    redisTemplate.delete(SessionServiceImpl.sessionKey(userId));

    return ReturnInformation.of(200, null, "密码已修改，请重新登录");
}
```

> 顺序很重要：**先校验旧 token 通过网关，再递增版本**。递增后本次请求可以正常返回 200，从下一次请求开始旧 token 全部 401。

### 7.3 禁用账号 / 删除用户

与改密同理，`UserInfoServiceImpl.Login` 里已有的 `status = 0` 与 `is_deleted = 0` 校验只拦「新登录」；要拦已经发出去的旧 token，管理员禁用账号时也必须执行：

```sql
UPDATE sys_user SET status = 1, token_version = token_version + 1, updated_at = NOW() WHERE id = #{userId};
```
并同步 `SET jwt:ver:{userId} <新版本>`。

### 7.4 角色 / 权限变更

| 变更类型 | 处理方式 |
|---|---|
| 角色或权限调整 | 删除 `jwt:perms:{userId}` 缓存，让权限下次重建（配合 v1 文档 6.3）；**无需**递增 `token_version`，用户不必重新登录 |
| 账号被降级 / 吊销敏感角色 | 若要求立即重新认证，则同样递增 `token_version` |

---

## 8. 网关鉴权链改造

### 8.1 `AuthGlobalFilter` 完整改造版

放在 `service-gateway/.../filter/AuthGlobalFilter.java`。**全程使用 `ReactiveStringRedisTemplate`，禁止 `.block()`，禁止引入 Spring MVC starter。**

```java
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class AuthGlobalFilter implements WebFilter {

    @Value("${jwt.prefix}") private String prefix;
    @Value("${jwt.header}") private String header;
    @Value("${jwt.secret}") private String secret;

    @Autowired private ReactiveStringRedisTemplate reactiveRedis;

    private static final List<String> WHITE_LIST = List.of(
            "/user-serv/user_into/login",
            "/user-serv/user_into/register",
            "/user-serv/user_into/refresh"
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
            return unauthorized(exchange, "MISSING_TOKEN");
        }

        final DecodedJWT jwt;
        try {
            jwt = JWT.require(Algorithm.HMAC256(secret))
                     .build().verify(auth.substring(prefix.length()));
            if (!"access".equals(jwt.getClaim("type").asString())) {
                return unauthorized(exchange, "INVALID_TOKEN_TYPE");
            }
        } catch (Exception e) {
            return unauthorized(exchange, "INVALID_TOKEN");
        }

        String jti = jwt.getId();
        String userId = jwt.getSubject();
        String sessionKey = "jwt:session:" + userId;
        String versionKey = "jwt:ver:" + userId;
        String expectedVer = jwt.getClaim("ver") == null ? "0"
                : String.valueOf(jwt.getClaim("ver").asLong());

        // ① 黑名单（沿用 v1）
        return reactiveRedis.hasKey("jwt:blacklist:" + jti)
                .defaultIfEmpty(false)
                .flatMap(blacklisted -> {
                    if (Boolean.TRUE.equals(blacklisted)) {
                        return unauthorized(exchange, "KICKED");
                    }
                    // ② 令牌版本比对（改密 / 禁用即失效）
                    return reactiveRedis.opsForValue().get(versionKey)
                            .defaultIfEmpty("0")
                            .flatMap(currentVer -> {
                                if (!expectedVer.equals(currentVer)) {
                                    return unauthorized(exchange, "PASSWORD_CHANGED");
                                }
                                // ③ 活跃会话存在性校验（单点登录 / 强制下线）
                                return reactiveRedis.opsForZSet().score(sessionKey, jti)
                                        .flatMap(score -> {
                                            if (score == null) {
                                                return unauthorized(exchange, "SESSION_EXPIRED");
                                            }
                                            ServerHttpRequest req = exchange.getRequest().mutate()
                                                    .header("X-User-Id", userId)
                                                    .header("X-Username", jwt.getClaim("username").asString())
                                                    .header("X-Jti", jti)
                                                    .header("X-Exp", String.valueOf(jwt.getExpiresAt().getTime() / 1000))
                                                    .header("X-Roles", jwt.getClaim("roles") == null ? ""
                                                            : jwt.getClaim("roles").asString())
                                                    .build();
                                            return chain.filter(exchange.mutate().request(req).build());
                                        });
                            });
                })
                // Redis 异常 → fail-closed，避免黑名单失效导致越权
                .onErrorResume(e -> unauthorized(exchange, "AUTH_SERVICE_UNAVAILABLE"));
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange, String reason) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().set("X-Auth-Reason", reason);
        String msg = switch (reason) {
            case "KICKED" -> "账号已在其他设备登录或已被下线";
            case "PASSWORD_CHANGED" -> "密码或账号状态已变更，请重新登录";
            case "SESSION_EXPIRED" -> "会话已失效，请重新登录";
            case "AUTH_SERVICE_UNAVAILABLE" -> "认证服务暂不可用，请稍后重试";
            default -> "未登录或令牌无效";
        };
        byte[] body = ("{\"code\":401,\"msg\":\"" + msg + "\"}").getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }
}
```

### 8.2 校验顺序说明

| 顺序 | 检查项 | 成本 | 失败原因码 |
|---|---|---|---|
| 1 | 白名单 / OPTIONS | 本地 | — |
| 2 | `Authorization` 前缀 | 本地 | `MISSING_TOKEN` |
| 3 | 签名 + `exp` + `type` | 本地 CPU | `INVALID_TOKEN` |
| 4 | `EXISTS jwt:blacklist:{jti}` | 1 次 Redis | `KICKED` |
| 5 | `GET jwt:ver:{userId}` 比对 `ver` | 1 次 Redis | `PASSWORD_CHANGED` |
| 6 | `ZSCORE jwt:session:{userId} jti` | 1 次 Redis | `SESSION_EXPIRED` |

> **后续优化**：3 次 Redis 往返可用一段 Lua 脚本合并成 1 次 RTT（对 `EVALSHA` 做缓存），在高并发网关下收益明显；一期先保证功能正确，二期再优化。

### 8.3 角色头 `X-Roles` 的来源

若需要网关透传角色，登录时从 RBAC 五表查出角色编码列表写入 JWT claim `roles`：

```java
.withClaim("roles", roleCodeList)   // List<String>，验证时用 asArray(String.class)
```

注意：角色变更后已签发 token 里的 `roles` 不会自动更新，所以**涉及权限收紧的操作要么清 `jwt:perms:{userId}` 由下游实时查库，要么递增 `token_version` 强制重登**。

---

## 9. 后端改造清单

### 9.1 `UserInfoServiceImpl.Login` 改造

```java
@Override
public ReturnInformation Login(String username, String password) {
    if (StringUtils.isEmpty(username)) return ReturnInformation.of(0, null, "用户名不能为空");
    if (StringUtils.isEmpty(password)) return ReturnInformation.of(0, null, "密码不能为空");

    SysUser user = sysUserMapper.selectByUserName(username);
    if (user == null) return ReturnInformation.of(0, null, "用户不存在");
    if (!Byte.valueOf((byte) 0).equals(user.getStatus())
            || !Byte.valueOf((byte) 0).equals(user.getIsDeleted())) {
        return ReturnInformation.of(403, null, "账号已禁用");
    }
    // 建议改为注入的 this.passwordEncoder，并在密码错误分支返回 null 而非完整 SysUser
    if (!passwordEncoder.matches(password, user.getPasswordHash())) {
        return ReturnInformation.of(0, null, "用户名或密码错误");   // 脱敏，避免泄露 passwordHash
    }

    long version = user.getTokenVersion() == null ? 0L : user.getTokenVersion();
    String accessToken = jwtUtil.createToken(user.getId(), user.getUsername(), version, null);

    // v2 新增：登记活跃会话 + 单点登录淘汰 + 初始化版本缓存
    sessionService.initVersionIfAbsent(user.getId(), version);
    sessionService.onLoginSuccess(user.getId(), accessToken);
    sysUserMapper.updateLastLoginAt(user.getId(), new Date());

    LoginResponse resp = new LoginResponse(
            accessToken, user.getId(), user.getUsername(), user.getNickname());
    return ReturnInformation.of(200, resp, "登陆成功");
}
```

### 9.2 `UserInfo.java` 的 logout 同步清理会话

现有 `logout` 已写黑名单，v2 需额外从 ZSET 移除：

```java
@PostMapping("/logout")
public ReturnInformation logout(@RequestHeader("X-Jti") String jti,
                                @RequestHeader("X-User-Id") Long userId,
                                @RequestHeader("X-Exp") long expSeconds) {
    long ttl = Math.max(1, expSeconds - System.currentTimeMillis() / 1000);
    redisTemplate.opsForValue().set(
            SessionServiceImpl.blacklistKey(jti), "LOGOUT", ttl, TimeUnit.SECONDS);
    redisTemplate.opsForZSet().remove(SessionServiceImpl.sessionKey(userId), jti);
    return ReturnInformation.of(200, null, "退出成功");
}
```

### 9.3 新增 / 修改文件总表

| 模块 | 文件 | 动作 | 职责 |
|---|---|---|---|
| `user-permissions` | `entity/SysUser.java` / `mapper/SysUserMapper.xml` | 修改 | 增加 `tokenVersion`、`lastLoginAt` 映射 |
| `user-permissions` | `mapper/SysUserMapper.java` (+ XML) | 修改 | `incrementTokenVersion`、`updatePasswordAndBumpVersion`、`updateLastLoginAt` |
| `user-permissions` | `utils/JwtUtil.java` | 修改 | 增加 `ver`/`device` claim、`verify()`、`remainingSeconds()` |
| `user-permissions` | `service/SessionService.java` + `impl/SessionServiceImpl.java` | 新增 | 会话登记、单点登录淘汰、版本初始化 |
| `user-permissions` | `service/impl/UserInfoServiceImpl.java` | 修改 | 登录调用 `SessionService`，密码错误脱敏 |
| `user-permissions` | `controller/UserInfo.java` | 修改 | logout 清理 ZSET；新增 sessions / kick / kickout / change-password |
| `service-gateway` | `filter/AuthGlobalFilter.java` | 修改 | 增加版本比对、ZSET 会话校验、`X-Auth-Reason`、fail-closed |
| 两侧 | `application.yaml` | 修改 | 增加 `auth.sso.*` 等配置 |

---

## 10. 配置项与接口清单

### 10.1 两侧 `application.yaml` 追加

`service-gateway` 与 `user-permissions` 都加：

```yaml
auth:
  sso:
    enabled: true            # 是否开启多设备互斥
    max-sessions: 1          # 单账号最大同时在线数
```

`jwt.*` 与 `spring.data.redis.*` 保持现状不变；生产环境 `jwt.secret` 必须通过环境变量 `JWT_SECRET` 注入，不要用默认值。

### 10.2 接口清单

| 方法 | 路径 | 鉴权 | 用途 |
|---|---|---|---|
| POST | `/user-serv/user_into/login` | 白名单 | 登录，签发 JWT 并写 Redis 会话 |
| POST | `/user-serv/user_into/logout` | JWT | 注销当前设备 |
| POST | `/user-serv/user_into/change-password` | JWT | 改密并递增 `token_version` |
| GET | `/user-serv/user_into/sessions` | JWT | 查询本人在线设备 |
| DELETE | `/user-serv/user_into/sessions/{jti}` | JWT | 踢本人指定设备 |
| POST | `/user-serv/user_into/users/{userId}/kickout` | JWT + ADMIN | 管理员踢指定用户全部设备 |

> 新增接口**一律不进 `WHITE_LIST`**；若把任何管理接口误加进白名单，网关会跳过 `X-User-Id` 注入，鉴权形同虚设。

---

## 11. 前端配合

`src/utils/request.js` 的响应拦截器已有 401 分支，v2 只需读取 `X-Auth-Reason` 做差异化提示：

```js
if (status === 401) {
  const reason = error.response?.headers?.['x-auth-reason'] || ''
  clearAuth()
  if (!error.config?.skipAuthRedirect && window.location.pathname !== '/login') {
    const tip = {
      KICKED: '账号已在其他设备登录，请重新登录',
      PASSWORD_CHANGED: '密码或账号状态已变更，请重新登录',
      SESSION_EXPIRED: '会话已失效，请重新登录',
      AUTH_SERVICE_UNAVAILABLE: '认证服务暂不可用，请稍后重试'
    }[reason] || '登录已过期，请重新登录'
    ElMessage.error(tip)
    window.location.href = '/login'
  }
}
```

新增「在线设备管理」页面时，调用 `GET /user_into/sessions` 展示列表，点「下线」调 `DELETE /user_into/sessions/{jti}`；改密页调 `POST /user_into/change-password`，成功后按提示跳转登录页。

---

## 12. 实施步骤与验证清单

### 12.1 顺序（建议分三步灰度）

1. **DB + JWT**：执行 `ALTER TABLE`，改 `JwtUtil` 加 `ver` claim，登录时读取 `token_version`；此时网关尚未校验 `ver`，不影响线上；
2. **Redis 会话写入**：上线 `SessionServiceImpl`，登录写 `jwt:session:{userId}` 与 `jwt:ver:{userId}`，但网关只启用黑名单校验；观察 Redis 数据与旧 token 兼容性；
3. **网关强校验 + 业务接口**：上线 v2 版 `AuthGlobalFilter`（版本 + ZSET 校验）与 sessions / kick / kickout / change-password 接口；前端接入 `X-Auth-Reason`。

### 12.2 curl 验证

```bash
# 1. 浏览器/终端 A 登录，保存 tokenA
curl -s -X POST 'http://localhost:9080/user-serv/user_into/login' \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  -d 'username=admin&password=123456'

# 2. 终端 B 再登录一次（max-sessions=1），保存 tokenB
# 3. 用 tokenA 访问受保护接口 → 应 401，X-Auth-Reason: KICKED
curl -i -H "Authorization: Bearer $TOKEN_A" \
  'http://localhost:9080/user-serv/user_into/sessions'

# 4. 用 tokenB 查在线设备 → 应只看到 1 条
# 5. tokenB 调改密接口 → 200
# 6. 再用 tokenB 访问任何接口 → 应 401，X-Auth-Reason: PASSWORD_CHANGED
# 7. 重新登录拿到 tokenC → 正常访问（ver 已更新）
```

### 12.3 Redis 现场核对

```bash
redis-cli -a 123456 ZRANGE jwt:session:1 0 -1 WITHSCORES
redis-cli -a 123456 GET jwt:ver:1
redis-cli -a 123456 KEYS 'jwt:blacklist:*'
```

---

## 13. 风险、边界与降级策略

| 风险 | 说明 | 应对 |
|---|---|---|
| **Redis 宕机** | 网关 3 次 Redis 调用失败 | 本方案选 **fail-closed**（401），宁可拒绝也不放行已注销 token；生产需 Redis 主从/哨兵或集群 |
| **Redis 数据丢失** | `jwt:ver:{userId}` 或会话 ZSET 消失 | 网关 `defaultIfEmpty("0")` 与 ZSCORE 缺失都会 401，用户重新登录即自动从 DB 重建版本与会话；不会越权，只影响体验 |
| **版本缓存与 DB 不一致** | 改密后 Redis SET 失败 | 用 DB 事务 + Redis 重试；极端情况下以 DB 为准，登录时按 DB 版本重建 `jwt:ver:{userId}` |
| **登录与会话写入非原子** | 签发 token 后写 Redis 失败 | 写 Redis 失败必须捕获并返回 500，**不返回 token**，避免产生「有效但无会话」的孤儿 token |
| **时钟漂移** | 网关与业务服务 exp 计算不一致 | 统一 NTP；TTL 统一按秒计算并留 1 秒缓冲 |
| **下游 8010 直接暴露** | 绕过网关伪造 `X-User-Id` | 生产环境用防火墙/容器网络隔离，只暴露 9080 网关 |
| **多端场景误杀** | 客服后台 + 移动端同时登录 | 通过 `auth.sso.enabled` 与 `max-sessions` 按业务调整；或按设备类型分组限会话数 |
| **性能** | 每请求 3 次 Redis | 单机局域网约 1~3ms；高并发时合并为 Lua 脚本一次 RTT |

---

## 14. 附录：文件清单与 Redis 命令速查

### 14.1 文档索引

| 文档 | 内容 |
|---|---|
| `project-informations/database-table-design/user-table.md` | RBAC 五表设计 |
| `project-informations/login-token-design.md` | v1：JWT 签发、网关验签、黑名单、双 Token、RBAC 路线 |
| `project-informations/login-token-design-2.md` | v2：登录写 Redis，单点登录、强制下线、改密即失效 |

### 14.2 Redis 命令速查

| 场景 | 命令 |
|---|---|
| 登录登记会话 | `ZADD jwt:session:{userId} {exp} {jti}` |
| 清理过期会话 | `ZREMRANGEBYSCORE jwt:session:{userId} 0 {now}` |
| 单点登录淘汰最早 N-1 个 | `ZRANGE jwt:session:{userId} 0 {count-max-1}` → 逐个写黑名单 → `ZREM` |
| 查询在线设备 | `ZRANGE jwt:session:{userId} 0 -1 WITHSCORES` |
| 网关校验会话 | `ZSCORE jwt:session:{userId} {jti}` |
| 网关校验版本 | `GET jwt:ver:{userId}` |
| 退出 / 踢人 | `SET jwt:blacklist:{jti} 1 EX {剩余秒数}` + `ZREM` |
| 改密 / 禁用 | `INCR` DB `token_version` → `SET jwt:ver:{userId} {新版本}` → `DEL jwt:session:{userId}` |
