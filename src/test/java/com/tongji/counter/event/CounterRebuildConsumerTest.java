package com.tongji.counter.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.counter.schema.CounterKeys;
import com.tongji.monitoring.MonitoringMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.support.Acknowledgment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CounterRebuildConsumerTest {

    @Test
    void replayRecordsSuccessMetricWhenSdsWriteSucceeds() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        Acknowledgment ack = mock(Acknowledgment.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CounterRebuildConsumer consumer = new CounterRebuildConsumer(
                objectMapper, redis, new MonitoringMetrics(registry));
        String message = objectMapper.writeValueAsString(CounterEvent.of("knowpost", "1", "like", 1, 42L, 1));

        when(redis.execute(any(), eq(java.util.List.of(CounterKeys.sdsKey("knowpost", "1"))), any(), any(), any(), any()))
                .thenReturn(1L);

        consumer.onMessage(message, ack);

        verify(ack).acknowledge();
        assertThat(registry.counter("zhiguang.counter.rebuild.replay",
                "result", "success").count()).isEqualTo(1.0);
    }

    @Test
    void replayRecordsFailureMetricWhenMessageCannotBeDeserialized() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        Acknowledgment ack = mock(Acknowledgment.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CounterRebuildConsumer consumer = new CounterRebuildConsumer(
                new ObjectMapper(), redis, new MonitoringMetrics(registry));

        consumer.onMessage("not-json", ack);

        assertThat(registry.counter("zhiguang.counter.rebuild.replay",
                "result", "failure").count()).isEqualTo(1.0);
    }
}
