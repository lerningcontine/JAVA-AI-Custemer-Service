package com.rootbridge.zhixiang.userpermissions.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Redis 白名单会话：
 *   jwt:session:{jti}               Hash  —— 本次登录的会话记录，TTL 与 JWT 同寿命
 *   jwt:user-sessions:{userId}      ZSET  —— 用户全部会话的 jti 索引（score=exp），用于按用户批量撤销
 * 网关每次请求校验 jwt:session:{jti} 是否存在；退出/停用/删除/改密/强制下线时删除会话即可立即失效。
 */
@Service
public class SessionManager {

    private static final Logger log = LoggerFactory.getLogger(SessionManager.class);

    public static final String SESSION_KEY_PREFIX = "jwt:session:";
    public static final String USER_INDEX_PREFIX = "jwt:user-sessions:";

    /** 索引 TTL 比会话多留 60 秒缓冲，避免索引比会话先过期导致的清理遗漏 */
    private static final long INDEX_TTL_BUFFER_SECONDS = 60L;

    /** 原子写入会话与用户索引，同时清理索引里已过期的 jti */
    private static final DefaultRedisScript<Long> CREATE_SESSION_SCRIPT = new DefaultRedisScript<>(
            "redis.call('HSET', KEYS[1], 'userId', ARGV[1], 'username', ARGV[2], 'jti', ARGV[3], 'exp', ARGV[4]) "
                    + "redis.call('EXPIRE', KEYS[1], ARGV[5]) "
                    + "redis.call('ZADD', KEYS[2], ARGV[4], ARGV[3]) "
                    + "redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', ARGV[6]) "
                    + "redis.call('EXPIRE', KEYS[2], ARGV[7]) "
                    + "return 1",
            Long.class);

    @Autowired
    private StringRedisTemplate redisTemplate;

    private String sessionKey(String jti) {
        return SESSION_KEY_PREFIX + jti;
    }

    private String userIndexKey(Long userId) {
        return USER_INDEX_PREFIX + userId;
    }

    /**
     * 登录时建立会话。Redis 异常或写入失败返回 false，调用方不得签发 token（fail-closed）。
     */
    public boolean createSession(Long userId, String username, String jti, long expSeconds) {
        long nowSeconds = System.currentTimeMillis() / 1000;
        long ttl = Math.max(1L, expSeconds - nowSeconds);
        long indexTtl = ttl + INDEX_TTL_BUFFER_SECONDS;
        try {
            Long result = redisTemplate.execute(
                    CREATE_SESSION_SCRIPT,
                    List.of(sessionKey(jti), userIndexKey(userId)),
                    String.valueOf(userId),
                    username == null ? "" : username,
                    jti,
                    String.valueOf(expSeconds),
                    String.valueOf(ttl),
                    String.valueOf(nowSeconds),
                    String.valueOf(indexTtl));
            return Long.valueOf(1L).equals(result);
        } catch (Exception e) {
            log.error("创建会话失败 userId={} jti={}", userId, jti, e);
            return false;
        }
    }

    /** 退出登录：删除当前会话并从用户索引中移除该 jti */
    public void deleteSession(Long userId, String jti) {
        try {
            redisTemplate.delete(sessionKey(jti));
            redisTemplate.opsForZSet().remove(userIndexKey(userId), jti);
        } catch (Exception e) {
            log.error("删除会话失败 userId={} jti={}", userId, jti, e);
            throw new IllegalStateException("会话注销失败，请稍后重试");
        }
    }

    /**
     * 作废某用户的全部会话（停用、删除、改密、强制下线）。
     *
     * @return 实际删除的会话数量；Redis 异常时抛 IllegalStateException，调用方重试即可（幂等）
     */
    public int revokeAll(Long userId) {
        try {
            String indexKey = userIndexKey(userId);
            Set<String> jtis = redisTemplate.opsForZSet().range(indexKey, 0, -1);
            int removed = 0;
            if (jtis != null && !jtis.isEmpty()) {
                List<String> keys = new ArrayList<>(jtis.size());
                for (String jti : jtis) {
                    keys.add(sessionKey(jti));
                }
                Long deleted = redisTemplate.delete(keys);
                removed = deleted == null ? 0 : deleted.intValue();
            }
            redisTemplate.delete(indexKey);
            return removed;
        } catch (Exception e) {
            log.error("清空用户会话失败 userId={}", userId, e);
            throw new IllegalStateException("会话清理失败，请稍后重试");
        }
    }
}
