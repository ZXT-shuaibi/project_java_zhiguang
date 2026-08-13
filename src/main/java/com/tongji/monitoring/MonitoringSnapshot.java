package com.tongji.monitoring;

import java.time.Instant;
import java.util.List;

public record MonitoringSnapshot(
        String applicationName,
        Instant generatedAt,
        long sdsKeyCount,
        long aggKeyCount,
        boolean sdsScanTruncated,
        boolean aggScanTruncated,
        String overallStatus,
        String sourceStatus,
        BitmapHealth bitmapHealth,
        KafkaReplayHealth kafkaReplay,
        List<MetricSummary> moduleMetrics,
        List<MetricSummary> metrics
) {
    public long bitmapKeyCount() {
        return bitmapHealth.scannedKeyCount();
    }

    public String bitmapStatus() {
        return bitmapHealth.status();
    }

    public boolean replayEnabled() {
        return kafkaReplay.enabled();
    }

    public String replayStatus() {
        return kafkaReplay.status();
    }
}
