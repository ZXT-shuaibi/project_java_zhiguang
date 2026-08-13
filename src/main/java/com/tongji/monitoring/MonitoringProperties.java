package com.tongji.monitoring;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;
import java.time.Duration;

@Component
@ConfigurationProperties(prefix = "monitoring")
@Data
public class MonitoringProperties {
    /**
     * 允许读取管理员监控快照的 JWT uid。默认空集合，避免部署时意外公开监控数据。
     */
    private Set<Long> adminUserIds = new HashSet<>();

    /** 单次快照中每类 Redis key 的最大扫描数量，防止监控请求成为 Redis 全量遍历。 */
    private int scanLimit = 500;

    /**
     * 兼容此前的监控配置；真实回放启用状态以 counter.rebuild.enabled 为准。
     */
    @Deprecated
    private boolean replayEnabled;

    private boolean kafkaLagEnabled = true;

    private String kafkaTopic = "counter-events";

    private String kafkaConsumerGroup = "counter-rebuild";

    private Duration kafkaTimeout = Duration.ofSeconds(2);

    /** 自动采样间隔，默认 30 秒。 */
    private long sampleIntervalMs = 30_000L;

    /** 应用启动后首次采样延迟，默认 5 秒。 */
    private long sampleInitialDelayMs = 5_000L;

    /** 需要稳定出现在管理员监控视图中的 API 模块。 */
    private Set<String> modules = new java.util.TreeSet<>();
}
