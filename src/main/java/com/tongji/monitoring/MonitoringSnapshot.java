package com.tongji.monitoring;

import java.time.Instant;

public record MonitoringSnapshot(
        String applicationName,
        Instant generatedAt,
        long bitmapKeyCount,
        long sdsKeyCount,
        long aggKeyCount,
        boolean replayEnabled,
        String sourceStatus,
        String bitmapStatus,
        String replayStatus
) {
}
