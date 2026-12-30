# JWT token 深入理解

> 从三段结构、HMAC 签名计算，到服务端验签、主动失效与安全边界，一篇讲透 JWT。
>
> 文中示例 token 由文中的演示密钥真实计算得出，所有中间值、命令都可以自行复核。

---

## 目录

1. [一句话结论](#1-一句话结论)
2. [JWT 的三段结构](#2-jwt-的三段结构)
3. [签名是怎么算出来的（HS256）](#3-签名是怎么算出来的hs256)
4. [服务端验签：比对而不是解密](#4-服务端验签比对而不是解密)
5. [一个请求的完整生命周期（14 步）](#5-一个请求的完整生命周期14-步)
6. [无状态 JWT 的短板：怎样做到主动失效](#6-无状态-jwt-的短板怎样做到主动失效)
7. [JWT 与 RSA 密码加密的区别](#7-jwt-与-rsa-密码加密的区别)
8. [安全边界与最佳实践](#8-安全边界与最佳实践)
9. [附录](#9-附录)

---

## 1. 一句话结论

- JWT 的校验是**验签**（重新算摘要并**比对**），**不是解密**。payload 只是 Base64URL 编码，任何人都能读出来。
- token 由三段组成：`header.payload.signature`。前两段是文本，第三段是对前两段的 HMAC-SHA256 摘要。
- 服务端分两步判断一次请求：
  1. **验签**：用密钥对 `header.payload` 重算签名，与第三段比对 → 回答「是不是本系统签发、内容有没有被改」；
  2. **查会话**（如果引入服务端会话）：`EXISTS jwt:session:{jti}` → 回答「这份凭证现在还有没有效（是否已退出 / 被停用 / 被踢 / 改密）」。
- 成熟的实践里，token **不携带**角色、菜单、权限码、账号状态；这些每次由服务端用用户 ID 实时查库或查缓存。否则权限变更要等 token 过期才生效。

---

## 2. JWT 的三段结构

### 2.1 示例 token

本文所有示例统一使用演示密钥 `demo-secret-for-blog-post` 计算，可复现；用户名、时间点为构造的演示值。

```
eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMDAwMSIsInVzZXJuYW1lIjoiemhhbmdzYW4iLCJ0eXBlIjoiYWNjZXNzIiwianRpIjoiOGYzYzFkMmUtNWI2YS00YzdkLTllMGYtMWEyYjNjNGQ1ZTZmIiwiaWF0IjoxNzk4MjY1NDAwLCJleHAiOjE3OTgyNzI2MDB9.I9373Gs0oV012gMs97jqLUlEm8ENeCgjQw1BYumhRBs
```

按 `.` 拆开：

| 段 | 内容（原始文本） | 长度 | 解码 / 本质 |
|---|---|---|---|
| ① Header | `eyJhbGciOiJIUzI1NiJ9` | 20 字节 | `{"alg":"HS256"}` |
| ② Payload | `eyJzdWIiOiIxMDAwMSIsInVzZXJuYW1lIjoiemhhbmdzYW4iLCJ0eXBlIjoiYWNjZXNzIiwianRpIjoiOGYzYzFkMmUtNWI2YS00YzdkLTllMGYtMWEyYjNjNGQ1ZTZmIiwiaWF0IjoxNzk4MjY1NDAwLCJleHAiOjE3OTgyNzI2MDB9` | 176 字节 | `{"sub":"10001","username":"zhangsan","type":"access","jti":"8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f","iat":1798265400,"exp":1798272600}` |
| ③ Signature | `I9373Gs0oV012gMs97jqLUlEm8ENeCgjQw1BYumhRBs` | 43 字符 | HMAC-SHA256 摘要的 Base64URL，**不可逆**，不含原文 |

### 2.2 Base64URL 只是编码

- 字母表为 `A-Z a-z 0-9 - _`，去掉 `=` 填充（JWT 约定无填充）。
- 每 3 字节 → 4 个字符；32 字节 → 44 字符（含 1 个 `=`）→ 去掉 `=` 后 43 字符。
- **编码 ≠ 加密**：拿到 token 的人把第 ①、② 段 Base64URL 解码就能看到 JSON，所以 payload 里不能放密码等敏感信息。
- 解码只用于「读」，不能证明内容没被改；证明靠第 ③ 段与验签。

### 2.3 payload 的六个字段

| 字段 | 示例值 | 含义 | 谁读、用来干什么 |
|---|---|---|---|
| `sub` | `10001` | 用户 ID | 服务端据此识别身份；网关可拆出后放进内部请求头 |
| `username` | `zhangsan` | 登录名 | 仅展示 / 日志，**不作授权依据** |
| `type` | `access` | token 类型 | 校验必须等于 `access`，否则拒绝（防止 refresh token 被当访问凭证用） |
| `jti` | `8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f` | 本次登录唯一编号（UUID） | 拼 `jwt:session:{jti}` 查白名单；退出时按它删会话；多设备各自不同 |
| `iat` | `1798265400` | 签发时刻（Unix 秒）= 2026-12-26 14:10:00（北京时间） | 记录用；服务端一般不依赖它做校验 |
| `exp` | `1798272600` | 过期时刻（Unix 秒）= 16:10:00（`iat + 7200` 秒） | 验签时自动校验；也用它可以算会话 TTL |

> 补充：JWT 标准里还有 `iss`（签发者）、`aud`（受众）、`nbf`（生效时间）等注册字段，按需使用即可。`type` 是自定义字段，不属于 RFC 7519 定义。

### 2.4 token 里没有什么

角色、权限码、菜单树、数据范围、密码哈希、账号状态都**不在** token 里。

它们由服务端在每次请求时用用户 ID 实时查库（或查缓存）。因此管理员改了角色，下一次请求立刻按新权限处理，不必等 token 过期；停用、删除、改密则通过删除会话立即生效。

---

## 3. 签名是怎么算出来的（HS256）

### 3.1 总公式

```
M = ASCII( H + "." + P )                              ← token 前两段原文 + 中间的点，不解码
B = HMAC-SHA256( K, M )                               ← 32 字节原始结果
A = Base64URL_无填充( B )                              ← token 第三段

K = UTF-8 字节( signing key / secret )
```

要点：参与计算的是 token 前两段的**文本本身**（Base64URL 形式），不是解码后的 JSON。header 段与 payload 段之间的那个 `.` 也算在输入里。

### 3.2 HMAC 内部公式（RFC 2104）

```
HMAC(K, M) = SHA256( (K' ⊕ opad) ‖ SHA256( (K' ⊕ ipad) ‖ M ) )

K'   = K 尾部补 0x00 到 64 字节（K 超过 64 字节时先 K' = SHA256(K) 再补 0x00 到 64 字节）
ipad = 0x36 重复 64 次
opad = 0x5c 重复 64 次
⊕    = 按字节异或；‖ = 字节拼接
```

HMAC-SHA256 是两次 SHA-256 嵌套：内层先算 `SHA256((K' ⊕ ipad) ‖ M)` 得到一个 32 字节摘要，外层把这个摘要接在 `(K' ⊕ opad)` 后面再哈希一次。

SHA-256 是 Merkle–Damgård 结构：消息先补位（追加 `0x80`、若干 `0x00`、再 64 位大端“原消息比特长度”，总长凑成 64 的倍数），每 64 字节做 64 轮压缩，初始 8 个 32 位寄存器为：

```
H0=6a09e667 H1=bb67ae85 H2=3c6ef372 H3=a54ff53a
H4=510e527f H5=9b05688c H6=1f83d9ab H7=5be0cd19
每轮：T1 = h + Σ1(e) + Ch(e,f,g) + Kt + Wt
      T2 = Σ0(a) + Maj(a,b,c)，然后寄存器轮换并更新 a..h
```

### 3.3 用示例数据逐步计算

可见参数：

| 参数 | 值 | 说明 |
|---|---|---|
| K | `demo-secret-for-blog-post`（25 字节） | 演示密钥，实际项目用足够长的随机串 |
| H | `eyJhbGciOiJIUzI1NiJ9`（20 字节） | token 第 ① 段 |
| P | `eyJzdWIiOiIxMDAwMSIsInVzZXJuYW1lIjoiemhhbmdzYW4iLCJ0eXBlIjoiYWNjZXNzIiwianRpIjoiOGYzYzFkMmUtNWI2YS00YzdkLTllMGYtMWEyYjNjNGQ1ZTZmIiwiaWF0IjoxNzk4MjY1NDAwLCJleHAiOjE3OTgyNzI2MDB9`（176 字节） | token 第 ② 段 |
| 算法 | HS256 = HMAC-SHA256 | 对称密钥签名算法 |

**第 1 步｜密钥展开**

```
K  = "demo-secret-for-blog-post"   → 25 字节
K' = 25 字节 + 39 个 0x00           → 64 字节
```

**第 2 步｜拼消息 M**

```
M = H + "." + P → 20 + 1 + 176 = 197 字节
```

**第 3 步｜内层 SHA-256**

```
SHA256( (K' ⊕ ipad) ‖ M )，输入 64 + 197 = 261 字节
= 24e411b3de8421bba93c1ebaf8a1a6373823926ae5b89518f7963fff8fb71ec0   （32 字节，inner）
```

**第 4 步｜外层 SHA-256 得到 B**

```
SHA256( (K' ⊕ opad) ‖ inner )，输入 64 + 32 = 96 字节
B = 23ddfbdc6b34a15d35da032cf7b8ea2d49449bc10d782823430d4162e9a1441b   （32 字节）
```

**第 5 步｜Base64URL 编码为第三段 A**

```
Base64URL_无填充(B) = I9373Gs0oV012gMs97jqLUlEm8ENeCgjQw1BYumhRBs   （43 字符）
```

把它接在 `H.P.` 后面，就得到 2.1 节那串完整的 token。

> 注意一个常见细节：第 3 步输入的 261 字节不是 64 的倍数，SHA-256 内部会先补位到 320 字节（5 个块）；第 4 步的 96 字节补位到 128 字节（2 个块）。这不影响上面的结果，HMAC 公式本身不关心补位。

### 3.4 自行校验命令

```bash
H='eyJhbGciOiJIUzI1NiJ9'
P='eyJzdWIiOiIxMDAwMSIsInVzZXJuYW1lIjoiemhhbmdzYW4iLCJ0eXBlIjoiYWNjZXNzIiwianRpIjoiOGYzYzFkMmUtNWI2YS00YzdkLTllMGYtMWEyYjNjNGQ1ZTZmIiwiaWF0IjoxNzk4MjY1NDAwLCJleHAiOjE3OTgyNzI2MDB9'
printf '%s' "$H.$P" | openssl dgst -sha256 -hmac 'demo-secret-for-blog-post' -binary \
  | openssl base64 -A | tr '+/' '-_' | tr -d '='
# 输出：I9373Gs0oV012gMs97jqLUlEm8ENeCgjQw1BYumhRBs
```

Python 等价写法：

```python
import hmac, hashlib, base64
K = b"demo-secret-for-blog-post"
M = (H + "." + P).encode()
B = hmac.new(K, M, hashlib.sha256).digest()
print(B.hex())
print(base64.urlsafe_b64encode(B).rstrip(b"=").decode())
```

### 3.5 密钥的配置与注意点

- 签发方与验签方必须使用**同一个** secret（HS256 是对称算法）；不一致则所有 token 都验签失败。
- 不要把 secret 写死在代码仓库里。应通过环境变量或配置中心注入足够长的随机串（建议 32 字节以上随机 hex/base64）。
- 原因：拿到任意一个合法 token 的人可以**离线**穷举候选 secret 来验证 HMAC，弱密钥会被猜出来，猜中即可伪造任意 payload 的 token。
- 轮换 secret 时，所有旧 token 的签名都会与新密钥算出的结果不一致 → 全部失效（用户需要重新登录）。
- 多服务共享密钥时，任何一方泄露都等于全部泄露；对安全要求更高的系统可改用 RS256 / ES256 非对称方案（签发方持私钥，验签方只持公钥）。

---

## 4. 服务端验签：比对而不是解密

### 4.1 比较的两个对象 A 与 B

| | 来源 | 形式 |
|---|---|---|
| **A** | 请求头 `Authorization: Bearer` 里 token 的第三段，服务端原样取出 | Base64URL 文本（43 字符），解码后是 32 字节 |
| **B** | 服务端**此刻**用 secret 对 token 前两段重新计算 HMAC-SHA256 得到的结果 | 32 字节原始摘要 |

以 Java 的 auth0 java-jwt 库为例：

```java
JWT.require(Algorithm.HMAC256(secret)).build().verify(token);
```

`verify` 内部顺序：按 `.` 拆三段 → 用 `Algorithm.HMAC256(secret)`（JCA `HmacSHA256`）对 `header.payload` 重算 → 把 token 第三段 Base64URL 解码 → 用 `MessageDigest.isEqual` 做**常量时间**逐字节比较 → 通过后再校验 `exp` 等时间字段 → 返回 `DecodedJWT`。

### 4.2 B 来自哪里、存在哪里

- B 不是从任何地方读出来的，而是由「token 前两段 + secret + HS256 算法」当场算出来的函数值。
- B **只存在于这次请求的内存里**，几毫秒后回收，不写 MySQL、不写 Redis、不返回给前端。
- 因为 HMAC 是确定性函数：只要 secret 不变、输入 `H.P` 不变，任何时候算出来的结果都一模一样。所以签发时算一次写进 token，验签时再算一次就能互相印证，不需要把 B 存起来。

### 4.3 为什么改 token 一定失败

设原 token 为 `H.P.sc`，服务端计算 `sc' = Base64URL(HMAC(secret, H + "." + P))`，比较 `sc' == sc`。

| 攻击者尝试 | 结果 |
|---|---|
| 改 `P`（例如把 `sub` 改成别人 ID），`sc` 不动 | `sc'` 随新 `P` 变化，与旧 `sc` 不一致 → 验签失败 |
| 改 `P` 的同时把第三段改成自己编的值 | 必须知道 secret 才能算出与新 `P` 匹配的签名；HMAC-SHA256 输出 256 位，猜中概率 2⁻²⁵⁶，不可行 |
| 改 `header` 中 `alg` 为 `none` 并删签名 | 服务端应固定指定算法（不要把 header 里的 `alg` 当作可信输入），算法不匹配直接失败；且 header 也参与签名，改了与旧签名对不上 |
| 把别人合法 token 的第三段搬到自己的 payload 上 | 服务端按你的 payload 算 `sc'`，与搬来的签名不相等 → 失败 |
| 原样复用合法 token | 验签通过（这正是“凭证”的含义），再进入下一步会话检查 |

> 「sc 对不上」不一定意味着被攻击：两端 secret 配置不一致、secret 轮换后旧 token 仍在用，也会落到同一个失败分支。

### 4.4 验签通过 ≠ 能访问

- **`exp` 过期**通常和签名错误走同一个异常分支，前端往往只能统一跳登录。
- **验签只证明“真不真”**（本系统签发、内容未被改），不证明“还能不能用”。用户退出、被停用、被踢、改密、被删除后的失效，要靠会话检查（见第 6 章）。
- 「凭证有效」= 验签通过 **且** 会话存在。

### 4.5 常见误解问答

| 问题 | 回答 |
|---|---|
| 服务端是解密 token 吗？ | 不是。payload 只是 Base64URL 编码，可直接读出；服务端做的是对 `H.P` 重算摘要并与第三段比对。 |
| 我把第三段 A 改了，服务端重算的 B 也改了，不就一致了？ | B 不是 token 里的字段，而是服务端每次现算的，输入是「改后的前两段 + 服务端的 secret」。改 A 容易，但让 A 等于新的 B 必须先知道 secret。 |
| 第三段是跟数据库 / Redis 里的签名比吗？ | 不是。跟服务端当场算出的 B 比；Redis 里只有会话记录，没有签名。 |
| 第三段是跟另一个 token 比吗？ | 不是。只与本次请求这串 token 前两段对应的重算结果比。 |
| 改了 payload 里的 `exp` 能延长有效期吗？ | 不能。`exp` 在签名输入内，改了 `exp` 旧签名即失效；且验签时会检查 `exp`。 |
| token 可以放角色或权限吗？ | 技术上可以，但会让权限变更滞后到 token 过期，也让 token 变长；更好的做法是权限放服务端，每次实时查。 |
| HS256 的密钥在前端吗？ | 不在。前端只持有 token，持密钥的是签发和验签的服务端。 |

---

## 5. 一个请求的完整生命周期（14 步）

下面用一个完整的例子，从登录到撤销，把 token 的一生走一遍。这里假设系统是「客户端 → 网关 → 认证服务 / 业务服务」的常见结构，会话存在 Redis 中。

### 5.1 示例设定

| 项 | 值 |
|---|---|
| 用户 | 张三：`userId=10001`，`username=zhangsan`，角色普通用户，账号状态正常 |
| 登录时间 | 2026-12-26 14:10:00（`iat=1798265400`），有效期 7200 秒，`exp=1798272600`（16:10:00） |
| 本次登录编号 | `jti=8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f` |
| 说明 | 请求经网关转发；示例里的接口路径、响应字段为示意 |

### 5.2 阶段一：登录签发（第 1~6 步）

**第 1 步｜前端提交登录**

```http
POST /auth/login
Content-Type: application/x-www-form-urlencoded

username=zhangsan&password=<RSA 密文>
```

- 前端可先取服务端 RSA 公钥把密码加密再提交（关于 RSA 与 JWT 的区别见第 7 章）。
- 登录接口在网关白名单中，直接放行。此刻还没有 JWT。

**第 2 步｜后端核对身份**

- 解密（如果用 RSA）后，用 BCrypt 等慢哈希比对密码；
- 检查账号状态：必须存在、启用、未删除。
- 失败分支：用户不存在 / 密码错 / 账号已禁用，直接返回失败，**均不会签发 token**。

**第 3 步｜生成 jti 与 exp**

```
jti = UUID.randomUUID()  → 8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
exp = now + 7200 秒       = 1798272600（16:10:00）
```

每次登录都新生成一个 `jti`，这样同一账号在不同设备上登录互不干扰。

**第 4 步｜签发 JWT**

- 把 `sub=10001`、`username=zhangsan`、`type=access`、`jti`、`iat`、`exp` 写入 payload；
- 用 `HMAC256(secret)` 对 `header.payload` 计算签名（见第 3 章），拼成三段的 token。

**第 5 步｜写入 Redis 白名单会话（Lua 原子执行）**

```
HSET  jwt:session:8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
      userId 10001
      username zhangsan
      jti 8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
      exp 1798272600
EXPIRE jwt:session:8f3c1d2e-... 7200

ZADD   jwt:user-sessions:10001 1798272600 8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
ZREMRANGEBYSCORE jwt:user-sessions:10001 -inf 1798265400
EXPIRE jwt:user-sessions:10001 7260
```

- 写会话**失败或 Redis 异常** → 返回 503「认证服务暂不可用」，**不返回 token**（fail-closed，避免出现“有 token 却无会话、每个请求都 401”的情况）。
- 写会话后再查一次库（并发兜底）：若账号刚好被停用/删除，撤销刚建的会话并返回失败。

**第 6 步｜返回并保存**

```json
{
  "code": 200,
  "data": {
    "accessToken": "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMDAwMSIs...I9373Gs0oV012gMs97jqLUlEm8ENeCgjQw1BYumhRBs",
    "userId": "10001",
    "username": "zhangsan",
    "nickname": "张三"
  },
  "msg": "登录成功"
}
```

前端保存 token（常见做法是 `localStorage`，安全性讨论见第 8 章），请求拦截器以后自动加 `Authorization: Bearer <token>`。

### 5.3 阶段二：请求穿过网关（第 7~11 步）

**第 7 步｜带着 token 请求业务接口**

```http
GET /api/menus
Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIi...MDB9.I9373Gs0oV012gMs97jqLUlEm8ENeCgjQw1BYumhRBs
```

**第 8 步｜去掉 `Bearer ` 前缀，拆三段**

- 得到 `H.P.sc`；解码 `P` 可见六个字段（只是读，未验真）。

**第 9 步｜验签与字段校验**

- 用 secret 重算 `sc'` 并与 `sc` 比对（见第 4 章）：一致；
- 校验 `exp` 未过、`type=access`、`jti` 非空；全部通过。
- 失败（签名不一致、过期、type 不对、缺 jti、格式错误）→

```http
HTTP/1.1 401 Unauthorized
Content-Type: application/json
X-Auth-Reason: INVALID_TOKEN

{"code":401,"msg":"登录凭证无效，请重新登录"}
```

**第 10 步｜查白名单会话**

```
Redis：EXISTS jwt:session:8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f  →  (integer) 1
```

- 返回 0 →

```http
HTTP/1.1 401 Unauthorized
X-Auth-Reason: SESSION_EXPIRED

{"code":401,"msg":"登录状态已失效，请重新登录"}
```

- Redis 访问异常 → 返回 `503`，**不要把存储故障伪装成“token 无效”**，否则前端会误判成登录过期并把用户踢到登录页。

**第 11 步｜注入身份头并转发下游**

```
X-User-Id   10001
X-Username  zhangsan
X-Jti       8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
X-Exp       1798272600
```

网关统一覆盖写入这些头，客户端伪造的同名头不起作用；下游不再解析 token，直接信任网关注入的身份。

### 5.4 阶段三：下游使用身份（第 12 步）

**第 12 步｜按 `X-User-Id` 查权限**

下游接口拿到 `X-User-Id` 后查数据库（如 RBAC 五表），得到菜单、权限码、角色，再判断是否允许本次操作。因为权限不在 token 里，管理员改了角色后，下一次请求立即生效。

### 5.5 阶段四：让 token 失效（第 13~14 步）

**第 13 步｜张三退出登录**

```http
POST /auth/logout
Authorization: Bearer <同一串 token>
```

- 网关验签通过、会话存在 → 注入 `X-User-Id` 与 `X-Jti`；
- 服务端删除这个 `jti` 对应的会话：

```
DEL  jwt:session:8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
ZREM jwt:user-sessions:10001 8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
```

- **再用同一串旧 token 请求**：第 9 步验签仍通过（字符串和 `exp` 都没变），但第 10 步 `EXISTS` 为 0 → `401 SESSION_EXPIRED`。
- 同一账号在另一台设备登录得到另一个 `jti`，其会话不受影响，只有本设备的 `jti` 被删。

**第 14 步｜管理员撤销（踢人 / 停用 / 删除 / 改密）**

管理员李四已登录，带自己的 token 操作张三：

```
POST /api/users/10001/kickout
```

- 服务端校验操作人权限（并禁止停用当前登录账号）；
- 执行按用户批量撤销：

```
ZRANGE jwt:user-sessions:10001 0 -1
  → [8f3c1d2e-...，9a1b2c3d-...（张三另一台设备的 jti）]
DEL  jwt:session:8f3c1d2e-...  jwt:session:9a1b2c3d-...
DEL  jwt:user-sessions:10001
```

- 返回被剔除的会话数；张三所有设备的旧 token 下一次请求均在第 10 步 `401 SESSION_EXPIRED`。
- 其他触发批量撤销的入口：停用账号、逻辑删除、修改密码。改密会连同当前设备一起清空会话；被停用/删除后再登录返回「账号已禁用」；重新启用账号也不会恢复旧 token（旧会话已删，需重新登录）。

### 5.6 各操作对 token 的影响总表

| 操作 | Redis 动作 | 旧 token 结果 |
|---|---|---|
| 登录 | 写 `jwt:session:{jti}` + `ZADD` 索引 | 新 token 可用 |
| 退出当前设备 | `DEL` 该 `jti` 会话 + `ZREM` 索引 | 该 token 401 `SESSION_EXPIRED`；其他设备仍可用 |
| 管理员踢人 | `revokeAll(userId)` | 该用户全部设备 401 |
| 停用账号 | `revokeAll(userId)` | 该用户全部设备 401；重登被拒 |
| 删除账号 | `revokeAll(userId)` | 该用户全部设备 401；重登被拒 |
| 修改密码 | `revokeAll(userId)` | 该用户全部设备 401；旧密码失效 |
| 手动删 Redis 会话 | `DEL jwt:session:{jti}` | 该 token 401 `SESSION_EXPIRED` |
| 自然过期 | 会话 key 随 TTL 过期 | 验签 `exp` 失败 → 401 `INVALID_TOKEN` |
| Redis 故障 | 无法查询 | 503 认证服务暂不可用 |

---

## 6. 无状态 JWT 的短板：怎样做到主动失效

### 6.1 纯无状态 JWT 的问题

标准 JWT 是无状态的：服务端不存任何东西，只靠验签和 `exp` 判断。这带来一个绕不开的问题——**签发出去的 token，在过期之前收不回来**：

- 用户点了“退出登录”，token 字符串还在，别人复制走照样能用；
- 管理员停用/删除账号，旧 token 在有效期内仍然能通过验签；
- 用户改了密码，旧设备的登录态还在；
- 想“踢掉某个用户的所有设备”，无状态方案无法表达。

常见的补丁方案有三种：

| 方案 | 做法 | 代价 |
|---|---|---|
| 缩短有效期 + refresh token | access token 只活几分钟，靠 refresh 续期 | 仍无法即时撤销，且需要额外的刷新逻辑 |
| 黑名单（blacklist） | 退出时把 `jti` 写进 Redis 黑名单，验签后查一下是否在黑名单 | 列表随退出操作增长；TTL 要覆盖 token 剩余有效期 |
| **白名单会话（whitelist）** | 登录时把 `jti` 写进 Redis，验签后查会话是否存在；失效操作**删除**会话 | Redis 里多存一份会话元数据；Redis 故障时影响鉴权 |

本文第 5 章讲的是**白名单**思路：网关只放行“会话存在”的 token，退出/停用/踢人/改密/删号都通过**删除**会话实现立即失效。它比黑名单更直观：不存在就是失效，也不会有“黑名单里塞了越来越多的 jti”的清理问题。

### 6.2 白名单会话的 Redis 设计

两条 key 各司其职：

| key | 类型 | 内容 | TTL | 作用 |
|---|---|---|---|---|
| `jwt:session:{jti}` | Hash | `userId`、`username`、`jti`、`exp` | `exp - now`（与 token 同寿） | 记录“这次登录是谁”，网关用 `EXISTS` 判断是否放行 |
| `jwt:user-sessions:{userId}` | ZSET | member = `jti`，score = `exp` | 会话 TTL + 60 秒缓冲 | 该用户所有会话的索引，用于按用户批量撤销，无需 `KEYS` 扫描 |

为什么需要第二条 key：按 `jti` 删除很简单（`DEL`），但“踢掉这个用户的全部设备”需要先知道该用户有哪些 `jti`，ZSET 正好提供这个索引。

登录时用一段 Lua 脚本原子地完成写入与过期清理；退出时删单个 Hash + 从 ZSET 移除；踢人/停用/改密时先 `ZRANGE` 取出全部 `jti`，逐个 `DEL` 会话，最后删掉索引本身。

### 6.3 失效体系的完整流程

可以记成四条判断：

1. **第 8 步**：拆段，决定“能不能读”；
2. **第 9 步**：验签 + 字段校验，决定“是不是真凭证”；
3. **第 10 步**：查会话存在，决定“这份凭证现在还活着吗”；
4. **第 12 步**：查库取权限，决定“这个身份能做什么”。

前两步只依赖 token 和密钥，不访问存储；第三步访问 Redis；第四步访问业务库。分层的意义在于：**凭证真伪**与**凭证是否有效**是两个问题，各自用合适的机制解决。

### 6.4 关于 Redis 可用性

引入白名单会话后，Redis 变成了鉴权链路的强依赖：

- Redis 故障时应返回 `503` 而不是 `401`，否则用户会莫名其妙被登出；
- 写入会话失败时**不能**把 token 发出去（fail-closed）；
- 会话数据需要持久化（例如开启 AOF）或至少能接受“Redis 重启后全员重新登录”的代价；
- 不要因为“怕 Redis 挂了”而退化成“查不到就放行”，那等于撤销机制失效。

---

## 7. JWT 与 RSA 密码加密的区别

登录流程里经常同时出现 RSA 和 JWT，但两者解决的是不同问题，不要混淆：

| | RSA 加密密码 | JWT 验签 |
|---|---|---|
| 算法 | RSA（公钥加密，如 RSA/ECB/PKCS1Padding → Base64） | HMAC-SHA256（HS256，对称密钥）或 RS256/ES256 |
| 服务端动作 | **真解密**：私钥解出明文密码，再与 BCrypt 哈希比对 | **比对**：重算摘要，与第三段比对；无任何“还原” |
| 密钥在哪 | 公钥可公开下发；私钥只在后端 | HS256 的 secret 只在后端，前端拿不到 |
| 解决的问题 | 避免密码明文出现在报文与访问日志里 | 证明 token 由本系统签发且内容未被篡改 |
| 是否可逆 | 可逆（解密还原明文） | 不可逆（摘要） |
| 替代 HTTPS 吗 | 不替代；只能降低明文泄露面 | 不替代 |

一句话：**RSA 保护的是“密码在传输中不被旁观”，JWT 保护的是“身份凭证不被伪造”**，链路本身仍然必须上 HTTPS。

---

## 8. 安全边界与最佳实践

- **必须上 HTTPS**：token 在请求头中传输，RSA 与 JWT 签名都不能替代 TLS。
- **payload 明文可读**：不要在 payload 里放手机号、密码、身份证等敏感信息，也不要放“角色/权限”来省一次查库。
- **签名密钥强随机并走环境变量**：用 32 字节以上的随机串，不写死在仓库；HS256 下签发方与验签方保持一致；轮换会使旧 token 全部失效。
- **固定校验算法**：不要让 token header 里的 `alg` 决定服务端用什么算法验签，避免 `alg=none` 之类的降级攻击。
- **内部身份头只在可信边界内有效**：网关注入 `X-User-Id` 的前提是下游服务不可被绕过直连；内网服务应做网络隔离，或让下游校验网关签名。
- **本地存储 token 的 XSS 风险**：token 存在 `localStorage` 时，页面一旦有 XSS 就可能被读走；需做好转义与 CSP。对安全要求更高的场景可考虑 HttpOnly Cookie（要同时处理 CSRF）。
- **单点互斥要单独设计**：多设备登录各自 `jti`、互不影响；同一账号的会话数上限、“后登录踢掉前登录”都需要额外实现。
- **登录失败限流 / 锁定 / 验证码 / 审计日志**：验签与 RSA 只解决身份真伪，不防暴力破解与撞库。
- **`exp` 过期与签名错误可区分原因码**：都返回 401 时前端只能统一跳登录；若需要精确提示，可在响应头里带原因码（如 `X-Auth-Reason`）。
- **refresh token 别当 access token 用**：用 `type` 字段做区隔，并在验签后强制校验。

---

## 9. 附录

### 9.1 命令速查

```bash
# 手工拆看 token
echo "$TOKEN" | cut -d. -f1 | base64 -d 2>/dev/null; echo
echo "$TOKEN" | cut -d. -f2 | base64 -d 2>/dev/null; echo

# 用 openssl 算 HS256 签名
printf '%s' "$H.$P" | openssl dgst -sha256 -hmac "$SECRET" -binary \
  | openssl base64 -A | tr '+/' '-_' | tr -d '='

# Redis 会话排查
HGETALL jwt:session:8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
TTL     jwt:session:8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
ZRANGE  jwt:user-sessions:10001 0 -1 WITHSCORES

# 模拟退出：删一个会话（该 token 下一次请求 401 SESSION_EXPIRED）
DEL     jwt:session:8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
ZREM    jwt:user-sessions:10001 8f3c1d2e-5b6a-4c7d-9e0f-1a2b3c4d5e6f
```

### 9.2 示例时间换算

| Unix 秒 | 北京时间 | 含义 |
|---|---|---|
| `1798265400` | 2026-12-26 14:10:00 | `iat` 签发 |
| `1798272600` | 2026-12-26 16:10:00 | `exp` 过期（+7200 秒） |

### 9.3 术语

| 术语 | 说明 |
|---|---|
| JWT | JSON Web Token，由 header/payload/signature 三段 Base64URL 文本以 `.` 连接 |
| HS256 | HMAC-SHA256，对称密钥签名算法；签发与验签用同一个 secret |
| RS256 | RSA-SHA256，非对称签名算法；私钥签发、公钥验签 |
| HMAC | 基于哈希的消息认证码：`H((K'⊕opad) ‖ H((K'⊕ipad) ‖ M))` |
| jti | JWT ID，本次登录唯一标识；常作 Redis 会话键与撤销索引成员 |
| Base64URL | URL 安全的 Base64 变体（`+/` → `-_`，去 `=` 填充） |
| 白名单会话 | 登录时在 Redis 写入会话记录，网关只放行“会话存在”的 token；删除会话即撤销 token |
