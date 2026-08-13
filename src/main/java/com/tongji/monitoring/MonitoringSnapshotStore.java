package com.tongji.monitoring;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;

/** 保存自动采样的最近结果，避免管理员请求触发高成本的全项目探测。 */
@Component
public class MonitoringSnapshotStore {

    private final AtomicReference<MonitoringSnapshot> latestSnapshot = new AtomicReference<>();
    private final AtomicLong sampleCount = new AtomicLong();
    private volatile Instant lastSampledAt;
    private volatile String lastStatus = "UNKNOWN";
    private volatile String lastError;

    private final MonitoringAlertStore alertStore;

    /** Spring 运行时使用告警存储；保留无参构造器兼容现有单元测试。 */
    @Autowired
    public MonitoringSnapshotStore(MonitoringAlertStore alertStore) {
        this.alertStore = alertStore;
    }

    public MonitoringSnapshotStore() {
        this.alertStore = null;
    }

    public void publish(MonitoringSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        latestSnapshot.set(snapshot);
        sampleCount.incrementAndGet();
        lastSampledAt = snapshot.generatedAt();
        lastStatus = snapshot.overallStatus();
        lastError = null;
        if (alertStore != null) {
            alertStore.reconcile(snapshot);
        }
    }

    public void recordFailure(RuntimeException exception) {
        lastError = exception == null ? "unknown monitoring sampling failure" : exception.getClass().getSimpleName();
        lastStatus = "DEGRADED";
    }

    public MonitoringSnapshot currentOr(Supplier<MonitoringSnapshot> source) {
        MonitoringSnapshot current = latestSnapshot.get();
        if (current != null) {
            return current;
        }
        // 首次调度尚未执行时提供一次即时快照，保证管理员不会得到空响应；随后仍由调度器维护采样窗口。
        MonitoringSnapshot sampled = source.get();
        publish(sampled);
        return sampled;
    }

    public Optional<MonitoringSnapshot> latest() {
        return Optional.ofNullable(latestSnapshot.get());
    }

    public MonitoringRuntimeStatus status() {
        return new MonitoringRuntimeStatus(
                true,
                sampleCount.get(),
                lastSampledAt,
                lastStatus,
                lastError,
                latestSnapshot.get() != null);
    }
}
