package com.tongji.monitoring;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MonitoringMetricsTest {

    @Test
    void incrementsTaggedCountersWithPrefix() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MonitoringMetrics metrics = new MonitoringMetrics(registry);

        metrics.increment("counter.kafka.publish", "topic", "counter-events", "result", "success");
        metrics.increment("counter.kafka.publish", "topic", "counter-events", "result", "success");

        assertThat(registry.counter(
                "zhiguang.counter.kafka.publish",
                "topic", "counter-events",
                "result", "success").count()).isEqualTo(2.0);
    }

    @Test
    void recordsTimersThroughSupplier() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MonitoringMetrics metrics = new MonitoringMetrics(registry);

        String result = metrics.record("counter.aggregation.flush", () -> "ok", "component", "aggregation");

        assertThat(result).isEqualTo("ok");
        assertThat(registry.timer(
                "zhiguang.counter.aggregation.flush",
                "component", "aggregation").count()).isEqualTo(1L);
    }
}
