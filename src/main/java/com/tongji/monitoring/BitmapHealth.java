package com.tongji.monitoring;

/**
 * 位图事实层的可用性检查结果。
 * 该检查验证 Redis 中位图是否可读取、类型正确且包含至少一个字节，
 * 不替代业务关系与位图内容的一致性审计。
 */
public record BitmapHealth(
        long scannedKeyCount,
        long nonEmptyKeyCount,
        long activeBitKeyCount,
        long emptyKeyCount,
        long invalidTypeKeyCount,
        boolean scanTruncated,
        String status
) {
}
