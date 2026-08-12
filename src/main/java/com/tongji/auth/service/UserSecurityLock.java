package com.tongji.auth.service;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * 按用户串行化安全事件、登录和刷新令牌的分布式锁。
 *
 * <p>锁键使用 Redis hash tag，使同一用户的临界区在 Redis Cluster 中保持同槽。
 * 锁保护“读取安全时间戳、撤销或写入 refresh token、签发 access token”的完整序列，
 * 防止安全事件完成后被在途刷新重新建立会话。</p>
 */
@Component
public class UserSecurityLock {

    private final RedissonClient redissonClient;

    public UserSecurityLock(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    /**
     * 在当前线程持有指定用户的可重入分布式锁期间执行操作。
     *
     * @param userId 用户 ID。
     * @param action 受保护操作。
     * @param <T> 返回类型。
     * @return 操作结果。
     */
    public <T> T withUserLock(long userId, LockedAction<T> action) {
        RLock lock = redissonClient.getLock("auth:sec:lock:{%d}".formatted(userId));
        lock.lock();
        try {
            return action.execute();
        } finally {
            lock.unlock();
        }
    }

    @FunctionalInterface
    public interface LockedAction<T> {
        T execute();
    }
}
