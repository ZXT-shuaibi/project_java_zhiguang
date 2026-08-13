package com.tongji.monitoring;

import java.time.Instant;

/** 监控告警的生命周期记录；告警只记录状态，不在监控线程中修改业务数据。 */
public record MonitoringAlert(
        String id,
        String severity,
        String status,
        String message,
        Instant firstDetectedAt,
        Instant lastDetectedAt,
        long occurrences
) {
}
