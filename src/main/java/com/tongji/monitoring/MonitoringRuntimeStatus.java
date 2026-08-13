package com.tongji.monitoring;

import java.time.Instant;

/** 管理员监控采样器自身的运行状态。 */
public record MonitoringRuntimeStatus(
        boolean enabled,
        long sampleCount,
        Instant lastSampledAt,
        String lastStatus,
        String lastError,
        boolean snapshotAvailable
) {
}
