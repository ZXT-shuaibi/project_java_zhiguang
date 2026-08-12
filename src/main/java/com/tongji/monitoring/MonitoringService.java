package com.tongji.monitoring;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Set;

@Service
public class MonitoringService {

    private final StringRedisTemplate redis;
    private final MonitoringProperties properties;
    private final String applicationName;

    public MonitoringService(StringRedisTemplate redis,
                             MonitoringProperties properties,
                             @Value("${spring.application.name:zhiguang}") String applicationName) {
        this.redis = redis;
        this.properties = properties;
        this.applicationName = applicationName;
    }

    public MonitoringSnapshot snapshot() {
        try {
            long bitmapCount = countKeys("bm:*");
            long sdsCount = countKeys("cnt:*");
            long aggCount = countKeys("agg:*");
            return new MonitoringSnapshot(
                    applicationName,
                    Instant.now(),
                    bitmapCount,
                    sdsCount,
                    aggCount,
                    properties.isReplayEnabled(),
                    "HEALTHY",
                    bitmapCount > 0 ? "HEALTHY" : "DEGRADED",
                    properties.isReplayEnabled() ? "READY" : "DISABLED"
            );
        } catch (Exception ex) {
            return new MonitoringSnapshot(
                    applicationName,
                    Instant.now(),
                    0L,
                    0L,
                    0L,
                    properties.isReplayEnabled(),
                    "DEGRADED",
                    "DEGRADED",
                    properties.isReplayEnabled() ? "READY" : "DISABLED"
            );
        }
    }

    private long countKeys(String pattern) {
        Set<String> keys = redis.keys(pattern);
        return keys == null ? 0L : keys.size();
    }
}
