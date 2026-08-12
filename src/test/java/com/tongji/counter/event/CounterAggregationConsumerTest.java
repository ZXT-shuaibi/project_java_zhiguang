package com.tongji.counter.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.counter.schema.CounterKeys;
import com.tongji.counter.schema.CounterSchema;
import com.tongji.monitoring.MonitoringMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CounterAggregationConsumerTest {

    @Test
    void flushRecordsTimerAndFieldSuccessMetric() {
        ObjectMapper objectMapper = new ObjectMapper();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hash = mock(HashOperations.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CounterAggregationConsumer consumer = new CounterAggregationConsumer(
                objectMapper, redis, new MonitoringMetrics(registry));
        String aggKey = CounterKeys.aggKey("knowpost", "1");

        when(redis.keys("agg:" + CounterSchema.SCHEMA_ID + ":*")).thenReturn(Set.of(aggKey));
        when(redis.opsForHash()).thenReturn(hash);
        when(hash.entries(aggKey)).thenReturn(Map.of("1", "3"));
        when(hash.size(aggKey)).thenReturn(0L);
        when(redis.execute(any(), eq(java.util.List.of(CounterKeys.sdsKey("knowpost", "1"))), any(), any(), any(), any()))
                .thenReturn(1L);

        consumer.flush();

        assertThat(registry.timer("zhiguang.counter.aggregation.flush",
                "component", "aggregation").count()).isEqualTo(1L);
        assertThat(registry.counter("zhiguang.counter.aggregation.flush.field",
                "result", "success").count()).isEqualTo(1.0);
    }
}
