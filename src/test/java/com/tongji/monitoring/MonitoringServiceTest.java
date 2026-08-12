package com.tongji.monitoring;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MonitoringServiceTest {

    @Test
    void snapshotReportsKeyCountsAndReplayStatus() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.keys("bm:*")).thenReturn(Set.of("bm:like:knowpost:1:0"));
        when(redis.keys("cnt:*")).thenReturn(Set.of("cnt:v1:knowpost:1"));
        when(redis.keys("agg:*")).thenReturn(Set.of("agg:v1:knowpost:1"));

        MonitoringProperties properties = new MonitoringProperties();
        properties.setReplayEnabled(true);
        MonitoringService service = new MonitoringService(redis, properties, "zhiguang");

        MonitoringSnapshot snapshot = service.snapshot();

        assertThat(snapshot.applicationName()).isEqualTo("zhiguang");
        assertThat(snapshot.bitmapKeyCount()).isEqualTo(1L);
        assertThat(snapshot.sdsKeyCount()).isEqualTo(1L);
        assertThat(snapshot.aggKeyCount()).isEqualTo(1L);
        assertThat(snapshot.replayEnabled()).isTrue();
        assertThat(snapshot.sourceStatus()).isEqualTo("HEALTHY");
        assertThat(snapshot.bitmapStatus()).isEqualTo("HEALTHY");
        assertThat(snapshot.replayStatus()).isEqualTo("READY");
        assertThat(snapshot.generatedAt()).isBeforeOrEqualTo(Instant.now());
    }

    @Test
    void snapshotFallsBackToDegradedStateWhenRedisFails() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.keys(anyString())).thenThrow(new IllegalStateException("boom"));

        MonitoringService service = new MonitoringService(redis, new MonitoringProperties(), "zhiguang");

        MonitoringSnapshot snapshot = service.snapshot();

        assertThat(snapshot.bitmapKeyCount()).isZero();
        assertThat(snapshot.sdsKeyCount()).isZero();
        assertThat(snapshot.aggKeyCount()).isZero();
        assertThat(snapshot.sourceStatus()).isEqualTo("DEGRADED");
        assertThat(snapshot.bitmapStatus()).isEqualTo("DEGRADED");
    }
}
