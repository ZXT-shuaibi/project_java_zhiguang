package com.tongji.monitoring;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 按固定周期采集 Redis、Kafka 和应用指标，形成项目级监控事实。 */
@Component
public class MonitoringScheduler {

    private final MonitoringService monitoringService;
    private final MonitoringSnapshotStore snapshotStore;

    public MonitoringScheduler(MonitoringService monitoringService,
                               MonitoringSnapshotStore snapshotStore) {
        this.monitoringService = monitoringService;
        this.snapshotStore = snapshotStore;
    }

    @Scheduled(
            fixedDelayString = "${monitoring.sample-interval-ms:30000}",
            initialDelayString = "${monitoring.sample-initial-delay-ms:5000}")
    public void sample() {
        try {
            snapshotStore.publish(monitoringService.snapshot());
        } catch (RuntimeException exception) {
            // 调度异常不能终止后续周期；保留上一份快照并将采样器自身标记为降级。
            snapshotStore.recordFailure(exception);
        }
    }
}
