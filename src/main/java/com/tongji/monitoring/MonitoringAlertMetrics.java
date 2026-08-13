package com.tongji.monitoring;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/** 将当前活动告警数暴露给 Prometheus，通知策略由部署侧维护。 */
@Component
public class MonitoringAlertMetrics {

    public MonitoringAlertMetrics(MeterRegistry registry, MonitoringAlertStore alertStore) {
        Gauge.builder("zhiguang.monitoring.alert.active", alertStore, MonitoringAlertStore::activeCount)
                .description("Number of active monitoring alerts")
                .register(registry);
    }
}
