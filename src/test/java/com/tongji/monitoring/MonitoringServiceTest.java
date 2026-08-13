package com.tongji.monitoring;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MonitoringServiceTest {

    @Test
    void snapshotReportsHealthyNonEmptyBitmapAndReplayStatus() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(
                cursorOf("bm:like:knowpost:1:0"),
                cursorOf("cnt:v1:knowpost:1"),
                cursorOf("agg:v1:knowpost:1")
        );
        when(redis.type("bm:like:knowpost:1:0")).thenReturn(DataType.STRING);
        when(redis.opsForValue()).thenReturn(values);
        when(values.size("bm:like:knowpost:1:0")).thenReturn(1L);
        when(redis.execute(any(org.springframework.data.redis.core.RedisCallback.class))).thenReturn(1L);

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
        assertThat(snapshot.bitmapHealth().nonEmptyKeyCount()).isEqualTo(1L);
        assertThat(snapshot.bitmapHealth().activeBitKeyCount()).isEqualTo(1L);
        assertThat(snapshot.generatedAt()).isBeforeOrEqualTo(Instant.now());
    }

    @Test
    void snapshotFallsBackToDegradedStateWhenRedisFails() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenThrow(new IllegalStateException("boom"));

        MonitoringService service = new MonitoringService(redis, new MonitoringProperties(), "zhiguang");

        MonitoringSnapshot snapshot = service.snapshot();

        assertThat(snapshot.bitmapKeyCount()).isZero();
        assertThat(snapshot.sdsKeyCount()).isZero();
        assertThat(snapshot.aggKeyCount()).isZero();
        assertThat(snapshot.sourceStatus()).isEqualTo("DEGRADED");
        assertThat(snapshot.bitmapStatus()).isEqualTo("DEGRADED");
    }

    @Test
    void degradedRedisSnapshotKeepsModuleMetricsAvailable() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenThrow(new IllegalStateException("boom"));
        io.micrometer.core.instrument.simple.SimpleMeterRegistry registry =
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        io.micrometer.core.instrument.Timer.builder("zhiguang.http.module.requests")
                .tag("module", "auth")
                .publishPercentiles(0.95)
                .register(registry)
                .record(12, java.util.concurrent.TimeUnit.MILLISECONDS);

        MonitoringSnapshot snapshot = new MonitoringService(
                redis, new MonitoringProperties(), registry, "zhiguang", false).snapshot();

        assertThat(snapshot.sourceStatus()).isEqualTo("DEGRADED");
        assertThat(snapshot.moduleMetrics()).extracting(metric -> metric.tags().get("module"))
                .containsExactly("auth");
    }

    @Test
    void snapshotIncludesKafkaReplayLagHealth() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf(), cursorOf(), cursorOf());
        KafkaReplayHealth kafkaHealth = new KafkaReplayHealth(
                true, 3L, 1L, "counter-events", "counter-rebuild", 4, 17L, "DEGRADED");
        KafkaReplayMonitor replayMonitor = (enabled, success, failure) -> kafkaHealth;

        MonitoringSnapshot snapshot = new MonitoringService(
                redis, new MonitoringProperties(), new io.micrometer.core.instrument.simple.SimpleMeterRegistry(),
                "zhiguang", true, replayMonitor).snapshot();

        assertThat(snapshot.kafkaReplay().topic()).isEqualTo("counter-events");
        assertThat(snapshot.kafkaReplay().consumerGroup()).isEqualTo("counter-rebuild");
        assertThat(snapshot.kafkaReplay().lag()).isEqualTo(17L);
        assertThat(snapshot.replayStatus()).isEqualTo("DEGRADED");
    }

    @Test
    void snapshotReportsReadableZeroBitmapWithoutTreatingItAsConfirmedCorruption() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf("bm:like:knowpost:1:0"), cursorOf(), cursorOf());
        when(redis.type("bm:like:knowpost:1:0")).thenReturn(DataType.STRING);
        when(redis.opsForValue()).thenReturn(values);
        when(values.size("bm:like:knowpost:1:0")).thenReturn(1L);
        when(redis.execute(any(org.springframework.data.redis.core.RedisCallback.class))).thenReturn(0L);

        MonitoringSnapshot snapshot = new MonitoringService(redis, new MonitoringProperties(), "zhiguang")
                .snapshot();

        assertThat(snapshot.sourceStatus()).isEqualTo("HEALTHY");
        assertThat(snapshot.bitmapHealth().activeBitKeyCount()).isZero();
        assertThat(snapshot.overallStatus()).isEqualTo("HEALTHY");
    }

    @Test
    void snapshotProvidesModuleLevelRequestMetrics() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf(), cursorOf(), cursorOf());
        io.micrometer.core.instrument.simple.SimpleMeterRegistry registry =
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        io.micrometer.core.instrument.Timer.builder("zhiguang.http.module.requests")
                .tags("module", "auth")
                .publishPercentiles(0.95)
                .publishPercentileHistogram()
                .register(registry)
                .record(25, java.util.concurrent.TimeUnit.MILLISECONDS);
        registry.counter("zhiguang.http.module.failures", "module", "auth").increment(2);

        MonitoringSnapshot snapshot = new MonitoringService(
                redis, new MonitoringProperties(), registry, "zhiguang", false).snapshot();

        MetricSummary summary = snapshot.moduleMetrics().stream()
                .filter(metric -> metric.tags().get("module").equals("auth"))
                .findFirst()
                .orElseThrow();
        assertThat(summary.name()).isEqualTo("zhiguang.http.module.requests");
        assertThat(summary.count()).isEqualTo(1L);
        assertThat(summary.failureCount()).isEqualTo(2L);
        assertThat(summary.p95Millis()).isNotNull();
    }

    @Test
    void snapshotIncludesConfiguredModulesWhenTheyHaveNoRequestsYet() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf(), cursorOf(), cursorOf());
        MonitoringProperties properties = new MonitoringProperties();
        properties.setModules(java.util.Set.of("auth", "search"));

        MonitoringSnapshot snapshot = new MonitoringService(
                redis, properties, new io.micrometer.core.instrument.simple.SimpleMeterRegistry(),
                "zhiguang", false).snapshot();

        assertThat(snapshot.moduleMetrics())
                .extracting(metric -> metric.tags().get("module"))
                .containsExactly("auth", "search");
        assertThat(snapshot.moduleMetrics()).allSatisfy(metric -> {
            assertThat(metric.count()).isZero();
            assertThat(metric.qps()).isZero();
            assertThat(metric.p95Millis()).isNull();
        });
    }

    @Test
    void snapshotKeepsOtherSourcesAvailableWhenKafkaInspectionFails() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf(), cursorOf(), cursorOf());
        KafkaReplayMonitor replayMonitor = (enabled, success, failure) -> {
            throw new IllegalStateException("Kafka unavailable");
        };

        MonitoringSnapshot snapshot = new MonitoringService(
                redis, new MonitoringProperties(), new io.micrometer.core.instrument.simple.SimpleMeterRegistry(),
                "zhiguang", true, replayMonitor).snapshot();

        assertThat(snapshot.sourceStatus()).isEqualTo("HEALTHY");
        assertThat(snapshot.kafkaReplay().status()).isEqualTo("UNKNOWN");
    }

    @Test
    void moduleFailureMetricsDoNotChangeOverallStatusWithoutFactLayerFailure() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf(), cursorOf(), cursorOf());
        io.micrometer.core.instrument.simple.SimpleMeterRegistry registry =
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        io.micrometer.core.instrument.Timer.builder("zhiguang.http.module.requests")
                .tags("module", "relation")
                .publishPercentiles(0.95)
                .publishPercentileHistogram()
                .register(registry)
                .record(10, java.util.concurrent.TimeUnit.MILLISECONDS);
        registry.counter("zhiguang.http.module.failures", "module", "relation").increment();

        MonitoringSnapshot snapshot = new MonitoringService(
                redis, new MonitoringProperties(), registry, "zhiguang", false).snapshot();

        assertThat(snapshot.moduleMetrics().stream()
                .filter(metric -> "relation".equals(metric.tags().get("module")))
                .findFirst()
                .orElseThrow()
                .failureCount()).isEqualTo(1L);
        assertThat(snapshot.overallStatus()).isEqualTo("HEALTHY");
    }

    @Test
    void snapshotMarksBitmapLayerDegradedWhenExistingBitmapIsEmpty() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf("bm:like:knowpost:1:0"), cursorOf(), cursorOf());
        when(redis.type("bm:like:knowpost:1:0")).thenReturn(DataType.STRING);
        when(redis.opsForValue()).thenReturn(values);
        when(values.size("bm:like:knowpost:1:0")).thenReturn(0L);

        MonitoringService service = new MonitoringService(redis, new MonitoringProperties(), "zhiguang");

        MonitoringSnapshot snapshot = service.snapshot();

        assertThat(snapshot.bitmapStatus()).isEqualTo("DEGRADED");
        assertThat(snapshot.bitmapHealth().emptyKeyCount()).isEqualTo(1L);
    }

    @Test
    void snapshotReportsZeroActiveBitmapWithoutClaimingStructuralCorruption() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf("bm:like:knowpost:1:0"), cursorOf(), cursorOf());
        when(redis.type("bm:like:knowpost:1:0")).thenReturn(DataType.STRING);
        when(redis.opsForValue()).thenReturn(values);
        when(values.size("bm:like:knowpost:1:0")).thenReturn(1L);
        when(redis.execute(any(org.springframework.data.redis.core.RedisCallback.class))).thenReturn(0L);

        MonitoringSnapshot snapshot = new MonitoringService(redis, new MonitoringProperties(), "zhiguang").snapshot();

        assertThat(snapshot.bitmapStatus()).isEqualTo("HEALTHY");
        assertThat(snapshot.bitmapHealth().activeBitKeyCount()).isZero();
    }

    @Test
    void snapshotMarksBitmapLayerDegradedWhenBitmapHasWrongRedisType() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf("bm:like:knowpost:1:0"), cursorOf(), cursorOf());
        when(redis.type("bm:like:knowpost:1:0")).thenReturn(DataType.SET);

        MonitoringSnapshot snapshot = new MonitoringService(redis, new MonitoringProperties(), "zhiguang").snapshot();

        assertThat(snapshot.bitmapStatus()).isEqualTo("DEGRADED");
        assertThat(snapshot.bitmapHealth().invalidTypeKeyCount()).isEqualTo(1L);
    }

    @Test
    void snapshotAggregatesCounterFailureMetricsByNameAndNonResultTags() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf(), cursorOf(), cursorOf());
        io.micrometer.core.instrument.simple.SimpleMeterRegistry registry =
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        registry.counter("zhiguang.counter.kafka.publish", "topic", "counter-events", "result", "success").increment(3);
        registry.counter("zhiguang.counter.kafka.publish", "topic", "counter-events", "result", "send_failure").increment(2);

        MonitoringService service = new MonitoringService(redis, new MonitoringProperties(), registry, "zhiguang", false);

        MetricSummary summary = service.snapshot().metrics().stream()
                .filter(metric -> metric.name().equals("zhiguang.counter.kafka.publish"))
                .findFirst()
                .orElseThrow();

        assertThat(summary.count()).isEqualTo(5L);
        assertThat(summary.failureCount()).isEqualTo(2L);
        assertThat(summary.tags()).containsEntry("topic", "counter-events");
    }

    @Test
    void snapshotIncludesServerRequestTimerForProjectWideEndpointVisibility() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf(), cursorOf(), cursorOf());
        io.micrometer.core.instrument.simple.SimpleMeterRegistry registry =
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        registry.timer("http.server.requests", "uri", "/api/v1/knowposts/feed", "status", "200")
                .record(20, java.util.concurrent.TimeUnit.MILLISECONDS);

        MonitoringService service = new MonitoringService(redis, new MonitoringProperties(), registry, "zhiguang", false);

        assertThat(service.snapshot().metrics())
                .extracting(MetricSummary::name)
                .contains("http.server.requests");
    }

    @Test
    void snapshotCountsServerErrorTimerAsFailure() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursorOf(), cursorOf(), cursorOf());
        io.micrometer.core.instrument.simple.SimpleMeterRegistry registry =
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        registry.timer("http.server.requests", "uri", "/api/v1/knowposts", "status", "500")
                .record(10, java.util.concurrent.TimeUnit.MILLISECONDS);

        MetricSummary summary = new MonitoringService(redis, new MonitoringProperties(), registry, "zhiguang", false)
                .snapshot().metrics().stream()
                .filter(metric -> metric.name().equals("http.server.requests"))
                .findFirst()
                .orElseThrow();

        assertThat(summary.failureCount()).isEqualTo(1L);
    }

    @Test
    void snapshotReportsWhenSdsAndAggregationScansAreTruncated() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        MonitoringProperties properties = new MonitoringProperties();
        properties.setScanLimit(1);
        when(redis.scan(any(ScanOptions.class))).thenReturn(
                cursorOf(),
                truncatedCursor("cnt:v1:knowpost:1"),
                truncatedCursor("agg:v1:knowpost:1")
        );

        MonitoringSnapshot snapshot = new MonitoringService(redis, properties, "zhiguang").snapshot();

        assertThat(snapshot.sdsScanTruncated()).isTrue();
        assertThat(snapshot.aggScanTruncated()).isTrue();
        assertThat(snapshot.overallStatus()).isEqualTo("DEGRADED");
    }

    @Test
    void snapshotMarksBitmapStatusDegradedWhenBitmapScanIsTruncated() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        MonitoringProperties properties = new MonitoringProperties();
        properties.setScanLimit(1);
        when(redis.scan(any(ScanOptions.class))).thenReturn(
                truncatedCursor("bm:like:knowpost:1:0"), cursorOf(), cursorOf());
        when(redis.type("bm:like:knowpost:1:0")).thenReturn(DataType.STRING);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.size("bm:like:knowpost:1:0")).thenReturn(1L);
        when(redis.execute(any(org.springframework.data.redis.core.RedisCallback.class))).thenReturn(1L);

        MonitoringSnapshot snapshot = new MonitoringService(redis, properties, "zhiguang").snapshot();

        assertThat(snapshot.bitmapHealth().scanTruncated()).isTrue();
        assertThat(snapshot.bitmapStatus()).isEqualTo("DEGRADED");
        assertThat(snapshot.overallStatus()).isEqualTo("DEGRADED");
    }

    private static Cursor<String> cursorOf(String... keys) {
        return new TestCursor(keys, false);
    }

    private static Cursor<String> truncatedCursor(String key) {
        return new TestCursor(new String[]{key}, true);
    }

    /** 真实轻量 Cursor，专门表达 SCAN 的结束或截断状态，避免 mock 迭代器造成伪测试失败。 */
    private static final class TestCursor implements Cursor<String> {
        private final String[] keys;
        private final boolean remainsOpenAfterLastKey;
        private int index;
        private boolean closed;

        private TestCursor(String[] keys, boolean remainsOpenAfterLastKey) {
            this.keys = keys;
            this.remainsOpenAfterLastKey = remainsOpenAfterLastKey;
        }

        @Override
        public boolean hasNext() {
            return index < keys.length || (remainsOpenAfterLastKey && !closed);
        }

        @Override
        public String next() {
            if (index >= keys.length) {
                throw new java.util.NoSuchElementException();
            }
            return keys[index++];
        }

        @Override
        public long getCursorId() {
            return 0L;
        }

        @Override
        public boolean isClosed() {
            return closed;
        }

        @Override
        public long getPosition() {
            return index;
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
