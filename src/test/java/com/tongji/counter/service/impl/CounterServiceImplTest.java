package com.tongji.counter.service.impl;

import com.tongji.counter.event.CounterEventProducer;
import com.tongji.counter.schema.CounterKeys;
import com.tongji.monitoring.MonitoringMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CounterServiceImplTest {

    @Test
    void likeRecordsChangedBitmapToggleMetric() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        CounterEventProducer eventProducer = mock(CounterEventProducer.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CounterServiceImpl service = new CounterServiceImpl(redis, eventProducer, eventPublisher,
                mock(RedissonClient.class), new MonitoringMetrics(registry));

        when(redis.execute(any(), eq(List.of(
                CounterKeys.bitmapKey("like", "knowpost", "1", 0L),
                CounterKeys.bitmapChunksKey("like", "knowpost", "1"))), any(Object[].class)))
                .thenReturn(1L);

        boolean changed = service.like("knowpost", "1", 42L);

        assertThat(changed).isTrue();
        verify(eventProducer).publish(any());
        assertThat(registry.counter("zhiguang.counter.bitmap.toggle",
                "metric", "like",
                "operation", "add",
                "result", "changed").count()).isEqualTo(1.0);
    }

    @Test
    void likeRecordsUnchangedBitmapToggleMetric() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        CounterEventProducer eventProducer = mock(CounterEventProducer.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CounterServiceImpl service = new CounterServiceImpl(redis, eventProducer, eventPublisher,
                mock(RedissonClient.class), new MonitoringMetrics(registry));

        when(redis.execute(any(), eq(List.of(
                CounterKeys.bitmapKey("like", "knowpost", "1", 0L),
                CounterKeys.bitmapChunksKey("like", "knowpost", "1"))), any(Object[].class)))
                .thenReturn(0L);

        boolean changed = service.like("knowpost", "1", 42L);

        assertThat(changed).isFalse();
        verifyNoInteractions(eventProducer);
        assertThat(registry.counter("zhiguang.counter.bitmap.toggle",
                "metric", "like",
                "operation", "add",
                "result", "unchanged").count()).isEqualTo(1.0);
    }
}
