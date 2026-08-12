package com.tongji.auth.token;

import java.util.OptionalLong;

/**
 * 用户 Access Token 安全时间戳存储。
 *
 * <p>安全事件写入时间戳 T；认证时若 JWT 的 {@code iat <= T}，该 Access Token
 * 必须被拒绝。实现需要保证写入单调，避免并发或乱序事件将 T 回退。</p>
 */
public interface SecurityTimestampStore {

    /**
     * 读取用户当前的安全时间戳。
     *
     * @param userId 用户 ID。
     * @return 键不存在时为空，否则为 epoch 秒。
     */
    OptionalLong getSecurityTimestamp(long userId);

    /**
     * 直接读取 Redis 中的安全时间戳，不使用本地缓存。
     *
     * <p>仅用于用户级安全锁保护的登录、刷新和安全事件临界区，以避免短 TTL 本地缓存
     * 影响新令牌签发与会话撤销的线性化判断。</p>
     *
     * @param userId 用户 ID。
     * @return 键不存在时为空，否则为 epoch 秒。
     */
    OptionalLong getSecurityTimestampFresh(long userId);

    /**
     * 原子写入不小于当前值的安全时间戳。
     *
     * @param userId 用户 ID。
     * @param epochSecond 安全事件的 UTC epoch 秒。
     * @return Redis 中最终生效的时间戳。
     */
    long recordSecurityEvent(long userId, long epochSecond);

    /**
     * 使当前实例中该用户的本地缓存立即失效。
     *
     * @param userId 用户 ID。
     */
    void invalidateLocalCache(long userId);
}
