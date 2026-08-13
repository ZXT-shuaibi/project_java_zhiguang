package com.tongji.monitoring;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaAdminReplayMonitorTest {

    @Test
    void disabledReplayDoesNotNeedKafkaAndReportsDisabled() {
        MonitoringProperties properties = new MonitoringProperties();
        KafkaAdminReplayMonitor monitor = new KafkaAdminReplayMonitor(new KafkaProperties(), properties);

        KafkaReplayHealth health = monitor.inspect(false, 4L, 2L);

        assertThat(health.status()).isEqualTo("DISABLED");
        assertThat(health.successCount()).isEqualTo(4L);
        assertThat(health.failureCount()).isEqualTo(2L);
        assertThat(health.lag()).isZero();
    }

    @Test
    void enabledReplayWithoutBootstrapServersReportsUnknown() {
        MonitoringProperties properties = new MonitoringProperties();
        KafkaAdminReplayMonitor monitor = new KafkaAdminReplayMonitor(new KafkaProperties(), properties);

        KafkaReplayHealth health = monitor.inspect(true, 0L, 0L);

        assertThat(health.status()).isEqualTo("UNKNOWN");
        assertThat(health.topic()).isEqualTo("counter-events");
        assertThat(health.consumerGroup()).isEqualTo("counter-rebuild");
    }

    @Test
    void lagCheckCanBeDisabledWithoutContactingKafka() {
        MonitoringProperties properties = new MonitoringProperties();
        properties.setKafkaLagEnabled(false);
        KafkaProperties kafkaProperties = new KafkaProperties();
        kafkaProperties.setBootstrapServers(java.util.List.of("localhost:9092"));
        KafkaAdminReplayMonitor monitor = new KafkaAdminReplayMonitor(kafkaProperties, properties);

        KafkaReplayHealth health = monitor.inspect(true, 0L, 0L);

        assertThat(health.status()).isEqualTo("UNKNOWN");
        assertThat(health.lag()).isZero();
    }
}
