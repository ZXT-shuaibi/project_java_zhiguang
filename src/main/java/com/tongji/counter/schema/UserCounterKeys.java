package com.tongji.counter.schema;

/**
 * 用户维度计数键生成工具。
 */
public final class UserCounterKeys {
    private UserCounterKeys() {}

    public static String sdsKey(long userId) {
        return "ucnt:" + userId; // 用户维度固定结构计数（SDS）键
    }

    /** 与 SDS 增量同脚本推进，用于拒绝覆盖重建期间的新事件。 */
    public static String generationKey(long userId) {
        return "ucnt:gen:" + userId;
    }

    public static String inflightKey(long userId) {
        return "ucnt:rebuild:inflight:" + userId;
    }

    public static String lockKey(long userId) {
        return "lock:ucnt-rebuild:" + userId;
    }

    public static String backoffKey(long userId) {
        return "ucnt:rebuild:backoff:" + userId;
    }
}

