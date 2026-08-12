package com.tongji.counter.service;

/**
 * 用户维度计数服务接口。
 *
 * <p>支持维护关注数、粉丝数、发文数、获赞数、获收藏数，并提供按需异步重建。</p>
 */
public interface UserCounterService {
    /** 增量更新关注数 */
    void incrementFollowings(long userId, int delta);
    /** 增量更新粉丝数 */
    void incrementFollowers(long userId, int delta);
    /** 增量更新发文数 */
    void incrementPosts(long userId, int delta);
    /** 增量更新获赞数（作者维度） */
    void incrementLikesReceived(long userId, int delta);
    /** 增量更新获收藏数（作者维度） */
    void incrementFavsReceived(long userId, int delta);
    /**
     * 请求后台按事实源重建用户计数。调用方不访问 Redis、数据库或分布式锁；重复请求会在本实例合并。
     */
    void requestRebuild(long userId);

    /**
     * 请求后台抽样核验关注与粉丝计数。查询失败时只记录失败，不以零值参与比较。
     */
    void requestVerification(long userId);
}

