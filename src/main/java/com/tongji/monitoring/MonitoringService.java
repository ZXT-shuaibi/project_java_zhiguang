package com.tongji.monitoring;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.HistogramSnapshot;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聚合管理员监控快照。
 * Redis 检查只验证事实层存储的可读性与基本完整性；
 * 业务事实的一致性需要由独立抽样或离线核对任务负责。
 */
@Service
public class MonitoringService {

    private static final String METRIC_PREFIX = "zhiguang.";

    private final StringRedisTemplate redis;
    private final MonitoringProperties properties;
    private final String applicationName;
    private final MeterRegistry meterRegistry;
    private final boolean rebuildEnabled;
    private final KafkaReplayMonitor kafkaReplayMonitor;
    private final Map<String, MeterSample> previousMetricSamples = new ConcurrentHashMap<>();

    public MonitoringService(StringRedisTemplate redis,
                             MonitoringProperties properties,
                             MeterRegistry meterRegistry,
                             @Value("${spring.application.name:zhiguang}") String applicationName,
                             @Value("${counter.rebuild.enabled:false}") boolean rebuildEnabled,
                             KafkaReplayMonitor kafkaReplayMonitor) {
        this.redis = redis;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.applicationName = applicationName;
        this.rebuildEnabled = rebuildEnabled;
        this.kafkaReplayMonitor = kafkaReplayMonitor;
    }

    /**
     * 为既有单元测试和直接调用保留的便捷构造器。
     */
    MonitoringService(StringRedisTemplate redis, MonitoringProperties properties, String applicationName) {
        this(redis, properties, new SimpleMeterRegistry(), applicationName, properties.isReplayEnabled(),
                (enabled, success, failure) -> new KafkaReplayHealth(enabled, success, failure,
                        properties.getKafkaTopic(), properties.getKafkaConsumerGroup(), 0, 0,
                        !enabled ? "DISABLED" : failure > 0 ? "DEGRADED" : "READY"));
    }

    MonitoringService(StringRedisTemplate redis, MonitoringProperties properties,
                      MeterRegistry meterRegistry, String applicationName,
                      boolean rebuildEnabled) {
        this(redis, properties, meterRegistry, applicationName, rebuildEnabled,
                (enabled, success, failure) -> new KafkaReplayHealth(enabled, success, failure,
                        properties.getKafkaTopic(), properties.getKafkaConsumerGroup(), 0, 0,
                        !enabled ? "DISABLED" : failure > 0 ? "DEGRADED" : "READY"));
    }

    MonitoringService(StringRedisTemplate redis, MonitoringProperties properties,
                      MeterRegistry meterRegistry, String applicationName,
                      boolean rebuildEnabled, KafkaReplayMonitor kafkaReplayMonitor) {
        this.redis = redis;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.applicationName = applicationName;
        this.rebuildEnabled = rebuildEnabled;
        this.kafkaReplayMonitor = kafkaReplayMonitor;
    }

    public MonitoringSnapshot snapshot() {
        try {
            BitmapHealth bitmapHealth = inspectBitmaps();
            ScanResult sdsKeys = scanKeys("cnt:*");
            ScanResult aggKeys = scanKeys("agg:*");
            KafkaReplayHealth replayHealth = replayHealth();
            List<MetricSummary> moduleMetrics = safeModuleMetricSummaries();
            List<MetricSummary> metrics = safeMetricSummaries();
            return new MonitoringSnapshot(
                    applicationName,
                    Instant.now(),
                    sdsKeys.keys().size(),
                    aggKeys.keys().size(),
                    sdsKeys.truncated(),
                    aggKeys.truncated(),
                    overallStatus(bitmapHealth, replayHealth, sdsKeys, aggKeys),
                    "HEALTHY",
                    bitmapHealth,
                    replayHealth,
                    moduleMetrics,
                    metrics
            );
        } catch (DataAccessException ex) {
            return unavailableSnapshot();
        } catch (RuntimeException ex) {
            return unavailableSnapshot();
        }
    }

    private MonitoringSnapshot unavailableSnapshot() {
        return new MonitoringSnapshot(
                applicationName,
                Instant.now(),
                0L,
                0L,
                false,
                false,
                "DEGRADED",
                "DEGRADED",
                new BitmapHealth(0L, 0L, 0L, 0L, 0L, false, "DEGRADED"),
                replayHealth(),
                safeModuleMetricSummaries(),
                safeMetricSummaries()
        );
    }

    private List<MetricSummary> safeModuleMetricSummaries() {
        try {
            return moduleMetricSummaries();
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private List<MetricSummary> safeMetricSummaries() {
        try {
            return metricSummaries();
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private BitmapHealth inspectBitmaps() {
        ScanResult keys = scanKeys("bm:*");
        long nonEmpty = 0;
        long activeBits = 0;
        long empty = 0;
        long invalidType = 0;
        for (String key : keys.keys()) {
            DataType type = redis.type(key);
            if (type != DataType.STRING) {
                invalidType++;
                continue;
            }
            Long size = redis.opsForValue().size(key);
            if (size == null || size == 0L) {
                empty++;
            } else {
                nonEmpty++;
                Long bitCount = redis.execute((RedisCallback<Long>) connection ->
                        connection.stringCommands().bitCount(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                if (bitCount != null && bitCount > 0L) {
                    activeBits++;
                }
            }
        }
        String status = (keys.keys().isEmpty() || keys.truncated() || empty > 0
                || invalidType > 0 || activeBits < nonEmpty)
                ? "DEGRADED" : "HEALTHY";
        return new BitmapHealth(keys.keys().size(), nonEmpty, activeBits, empty, invalidType,
                keys.truncated(), status);
    }

    /**
     * 监控请求必须避免 KEYS 的全库阻塞；每类键只扫描配置上限内的结果。
     */
    private ScanResult scanKeys(String pattern) {
        int limit = Math.max(1, properties.getScanLimit());
        List<String> keys = new ArrayList<>();
        ScanOptions options = ScanOptions.scanOptions().match(pattern).count(limit).build();
        try (Cursor<String> cursor = redis.scan(options)) {
            while (cursor.hasNext() && keys.size() < limit) {
                keys.add(cursor.next());
            }
            return new ScanResult(keys, cursor.hasNext());
        }
    }

    private KafkaReplayHealth replayHealth() {
        long success = counterValue("zhiguang.counter.rebuild.replay", "result", "success");
        long failure = counterValue("zhiguang.counter.rebuild.replay", "result", "failure");
        try {
            return kafkaReplayMonitor.inspect(rebuildEnabled, success, failure);
        } catch (RuntimeException ex) {
            return new KafkaReplayHealth(
                    rebuildEnabled,
                    success,
                    failure,
                    properties.getKafkaTopic(),
                    properties.getKafkaConsumerGroup(),
                    0,
                    0L,
                    rebuildEnabled ? "UNKNOWN" : "DISABLED");
        }
    }

    private String overallStatus(BitmapHealth bitmapHealth,
                                 KafkaReplayHealth replayHealth,
                                 ScanResult sdsKeys,
                                 ScanResult aggKeys) {
        return "DEGRADED".equals(bitmapHealth.status())
                || "DEGRADED".equals(replayHealth.status())
                || sdsKeys.truncated()
                || aggKeys.truncated()
                ? "DEGRADED" : "HEALTHY";
    }

    private long counterValue(String name, String... tags) {
        Counter counter = meterRegistry.find(name).tags(tags).counter();
        return counter == null ? 0L : (long) counter.count();
    }

    private List<MetricSummary> metricSummaries() {
        Instant sampledAt = Instant.now();
        Map<String, MutableMetricSummary> summaries = new LinkedHashMap<>();
        for (Meter meter : meterRegistry.getMeters()) {
            if (!isVisibleMetric(meter.getId().getName())) {
                continue;
            }
            String key = metricKey(meter.getId());
            MutableMetricSummary summary = summaries.computeIfAbsent(key,
                    ignored -> new MutableMetricSummary(meter.getId().getName(), visibleTags(meter.getId())));
            if (meter instanceof Counter counter) {
                long count = (long) counter.count();
                summary.count += count;
                if (isFailedResult(meter.getId())) {
                    summary.failureCount += count;
                }
            } else if (meter instanceof Timer timer) {
                summary.count += timer.count();
                if (isServerError(meter.getId())) {
                    summary.failureCount += timer.count();
                }
                summary.averageMillis = timer.mean(java.util.concurrent.TimeUnit.MILLISECONDS);
                summary.maxMillis = timer.max(java.util.concurrent.TimeUnit.MILLISECONDS);
                summary.p95Millis = percentile(timer.takeSnapshot());
            }
        }
        return summaries.values().stream()
                .map(summary -> summary.toImmutable(sampledAt, previousMetricSamples))
                .sorted(Comparator.comparing(MetricSummary::name))
                .toList();
    }

    private List<MetricSummary> moduleMetricSummaries() {
        Instant sampledAt = Instant.now();
        Map<String, MetricSummary> summaries = new HashMap<>();
        meterRegistry.getMeters().stream()
                .filter(meter -> meter instanceof Timer)
                .filter(meter -> "zhiguang.http.module.requests".equals(meter.getId().getName()))
                .filter(meter -> meter.getId().getTag("module") != null)
                .map(meter -> {
                    Timer timer = (Timer) meter;
                    String module = meter.getId().getTag("module");
                    long failures = moduleFailureCount(module);
                    String key = "module:" + module;
                    MeterSample previous = previousMetricSamples.put(key,
                            new MeterSample(timer.count(), sampledAt));
                    double qps = 0.0d;
                    if (previous != null && timer.count() >= previous.count()) {
                        long elapsedNanos = Duration.between(previous.sampledAt(), sampledAt).toNanos();
                        if (elapsedNanos > 0) {
                            qps = (timer.count() - previous.count()) * 1_000_000_000.0d / elapsedNanos;
                        }
                    }
                    return new MetricSummary(
                            timer.getId().getName(),
                            Map.of("module", module),
                            timer.count(),
                            failures,
                            qps,
                            timer.mean(java.util.concurrent.TimeUnit.MILLISECONDS),
                            timer.max(java.util.concurrent.TimeUnit.MILLISECONDS),
                            percentile(timer.takeSnapshot())
                    );
                })
                .forEach(summary -> summaries.put(summary.tags().get("module"), summary));

        Set<String> modules = new TreeSet<>(properties.getModules());
        modules.addAll(summaries.keySet());
        return modules.stream()
                .map(module -> summaries.getOrDefault(module, emptyModuleMetric(module)))
                .toList();
    }

    private MetricSummary emptyModuleMetric(String module) {
        return new MetricSummary(
                "zhiguang.http.module.requests",
                Map.of("module", module),
                0L,
                0L,
                0.0d,
                null,
                null,
                null);
    }

    private long moduleFailureCount(String module) {
        Counter counter = meterRegistry.find("zhiguang.http.module.failures")
                .tags("module", module)
                .counter();
        return counter == null ? 0L : (long) counter.count();
    }

    private Double percentile(HistogramSnapshot snapshot) {
        for (ValueAtPercentile value : snapshot.percentileValues()) {
            if (Double.compare(value.percentile(), 0.95d) == 0) {
                return value.value(java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        }
        return null;
    }

    private String metricKey(Meter.Id id) {
        return id.getName() + visibleTags(id);
    }

    private boolean isVisibleMetric(String metricName) {
        return metricName.startsWith(METRIC_PREFIX) || "http.server.requests".equals(metricName);
    }

    private boolean isServerError(Meter.Id id) {
        if (!"http.server.requests".equals(id.getName())) {
            return false;
        }
        String status = id.getTag("status");
        return status != null && status.startsWith("5");
    }

    private boolean isFailedResult(Meter.Id id) {
        String result = id.getTag("result");
        return result != null && !"success".equals(result);
    }

    private Map<String, String> visibleTags(Meter.Id id) {
        Map<String, String> tags = new LinkedHashMap<>();
        id.getTags().stream()
                .filter(tag -> !"result".equals(tag.getKey()))
                .forEach(tag -> tags.put(tag.getKey(), tag.getValue()));
        return tags;
    }

    private record ScanResult(List<String> keys, boolean truncated) {
    }

    private static final class MutableMetricSummary {
        private final String name;
        private final Map<String, String> tags;
        private long count;
        private long failureCount;
        private Double averageMillis;
        private Double maxMillis;
        private Double p95Millis;

        private MutableMetricSummary(String name, Map<String, String> tags) {
            this.name = name;
            this.tags = tags;
        }

        private MetricSummary toImmutable(Instant sampledAt, Map<String, MeterSample> previousSamples) {
            String key = name + tags;
            MeterSample previous = previousSamples.put(key, new MeterSample(count, sampledAt));
            double qps = 0.0d;
            if (previous != null && count >= previous.count()) {
                long elapsedNanos = Duration.between(previous.sampledAt(), sampledAt).toNanos();
                if (elapsedNanos > 0) {
                    qps = (count - previous.count()) * 1_000_000_000.0d / elapsedNanos;
                }
            }
            return new MetricSummary(name, tags, count, failureCount, qps, averageMillis, maxMillis, p95Millis);
        }
    }

    private record MeterSample(long count, Instant sampledAt) {
    }
}
