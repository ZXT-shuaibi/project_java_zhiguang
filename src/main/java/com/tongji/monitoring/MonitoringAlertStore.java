package com.tongji.monitoring;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 保存当前进程的告警状态，供管理员查询。
 * 外部通知仍由 Prometheus/Alertmanager 根据导出的指标完成，避免监控模块耦合邮件或短信通道。
 */
@Component
public class MonitoringAlertStore {

    private final Map<String, MonitoringAlert> alerts = new LinkedHashMap<>();

    public synchronized void reconcile(MonitoringSnapshot snapshot) {
        Instant observedAt = snapshot.generatedAt();
        Map<String, String> current = new LinkedHashMap<>();
        if ("DEGRADED".equals(snapshot.bitmapStatus())) {
            current.put("bitmap-structure", "Redis bitmap structure is degraded");
        }
        if ("DEGRADED".equals(snapshot.replayStatus())) {
            current.put("kafka-replay", "Kafka replay consumer is degraded");
        }
        if ("DEGRADED".equals(snapshot.overallStatus())) {
            current.put("monitoring-overall", "One or more monitored sources are degraded");
        }

        for (Map.Entry<String, String> entry : current.entrySet()) {
            MonitoringAlert previous = alerts.get(entry.getKey());
            alerts.put(entry.getKey(), new MonitoringAlert(
                    entry.getKey(), "CRITICAL", "ACTIVE", entry.getValue(),
                    previous == null ? observedAt : previous.firstDetectedAt(),
                    observedAt, previous == null ? 1L : previous.occurrences() + 1L));
        }
        for (Map.Entry<String, MonitoringAlert> entry : new ArrayList<>(alerts.entrySet())) {
            MonitoringAlert previous = entry.getValue();
            if ("ACTIVE".equals(previous.status()) && !current.containsKey(entry.getKey())) {
                alerts.put(entry.getKey(), new MonitoringAlert(
                        previous.id(), previous.severity(), "RESOLVED", previous.message(),
                        previous.firstDetectedAt(), observedAt, previous.occurrences()));
            }
        }
    }

    public synchronized List<MonitoringAlert> list() {
        return alerts.values().stream()
                .sorted(Comparator.comparing(MonitoringAlert::lastDetectedAt).reversed())
                .toList();
    }

    public synchronized long activeCount() {
        return alerts.values().stream().filter(alert -> "ACTIVE".equals(alert.status())).count();
    }
}
