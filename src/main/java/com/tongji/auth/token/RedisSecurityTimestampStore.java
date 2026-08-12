package com.tongji.auth.token;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.tongji.auth.config.AuthProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 基于 Redis 的用户安全时间戳存储。
 *
 * <p>键空间为 {@code auth:sec:{userId}}，值为 UTC epoch 秒。Lua 脚本使用
 * {@code >=} 更新以保证单调性，同时允许同秒重试刷新 TTL。读取时只进行一次 Redis
 * GET；本地最多缓存 2 秒，安全事件完成后立即清除当前实例缓存。未来多实例可在
 * {@link #invalidateLocalCache(long)} 外围增加 Pub/Sub 广播。</p>
 */
@Component
public class RedisSecurityTimestampStore implements SecurityTimestampStore {

    private static final DefaultRedisScript<String> SET_MONOTONIC_TIMESTAMP = new DefaultRedisScript<>(
            "local cur = redis.call('GET', KEYS[1])\n"
                    + "if not cur or tonumber(ARGV[1]) >= tonumber(cur) then\n"
                    + "  redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2])\n"
                    + "end\n"
                    + "return redis.call('GET', KEYS[1])",
            String.class
    );

    private final StringRedisTemplate redisTemplate;
    private final Duration timestampTtl;
    private final Cache<Long, OptionalLong> localCache;
    private final ReentrantLock[] localLocks;

    public RedisSecurityTimestampStore(StringRedisTemplate redisTemplate, AuthProperties properties) {
        this.redisTemplate = redisTemplate;
        AuthProperties.SecurityTimestamp securityTimestamp = properties.getSecurityTimestamp();
        this.timestampTtl = securityTimestamp.resolveTtl(properties.getJwt().getAccessTokenTtl());
        this.localCache = Caffeine.newBuilder()
                .expireAfterWrite(securityTimestamp.getLocalCacheTtl())
                .maximumSize(10_000)
                .build();
        this.localLocks = new ReentrantLock[64];
        for (int index = 0; index < localLocks.length; index++) {
            localLocks[index] = new ReentrantLock();
        }
    }

    @Override
    public OptionalLong getSecurityTimestamp(long userId) {
        ReentrantLock lock = lockFor(userId);
        lock.lock();
        try {
            OptionalLong cached = localCache.getIfPresent(userId);
            if (cached != null) {
                return cached;
            }
            String value = redisTemplate.opsForValue().get(key(userId));
            OptionalLong timestamp = value == null ? OptionalLong.empty() : OptionalLong.of(Long.parseLong(value));
            localCache.put(userId, timestamp);
            return timestamp;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public OptionalLong getSecurityTimestampFresh(long userId) {
        ReentrantLock lock = lockFor(userId);
        lock.lock();
        try {
            String value = redisTemplate.opsForValue().get(key(userId));
            return value == null ? OptionalLong.empty() : OptionalLong.of(Long.parseLong(value));
        } finally {
            lock.unlock();
        }
    }

    @Override
    public long recordSecurityEvent(long userId, long epochSecond) {
        ReentrantLock lock = lockFor(userId);
        lock.lock();
        try {
            String result = redisTemplate.execute(
                    SET_MONOTONIC_TIMESTAMP,
                    List.of(key(userId)),
                    Long.toString(epochSecond),
                    Long.toString(timestampTtl.toSeconds())
            );
            if (result == null) {
                throw new IllegalStateException("Redis 未返回安全时间戳写入结果");
            }
            long effectiveTimestamp = Long.parseLong(result);
            localCache.invalidate(userId);
            return effectiveTimestamp;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void invalidateLocalCache(long userId) {
        ReentrantLock lock = lockFor(userId);
        lock.lock();
        try {
            localCache.invalidate(userId);
        } finally {
            lock.unlock();
        }
    }

    private static String key(long userId) {
        return "auth:sec:%d".formatted(userId);
    }

    private ReentrantLock lockFor(long userId) {
        return localLocks[Math.floorMod(Long.hashCode(userId), localLocks.length)];
    }
}
