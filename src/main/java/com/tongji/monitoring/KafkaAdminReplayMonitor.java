package com.tongji.monitoring;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 使用 Kafka Admin API 查询回放消费者组的 committed offset 与 topic latest offset。
 * 查询只在监控请求期间创建客户端，并使用较短超时，避免监控接口反过来拖慢业务。
 */
@Component
public class KafkaAdminReplayMonitor implements KafkaReplayMonitor {

    private final KafkaProperties kafkaProperties;
    private final MonitoringProperties monitoringProperties;
    private final SslBundles sslBundles;

    @org.springframework.beans.factory.annotation.Autowired
    public KafkaAdminReplayMonitor(KafkaProperties kafkaProperties,
                                   MonitoringProperties monitoringProperties,
                                   ObjectProvider<SslBundles> sslBundles) {
        this(kafkaProperties, monitoringProperties, sslBundles.getIfAvailable());
    }

    /** 未启用 TLS 的单元测试使用空 SSL bundle，覆盖默认 Kafka 配置路径。 */
    KafkaAdminReplayMonitor(KafkaProperties kafkaProperties,
                            MonitoringProperties monitoringProperties) {
        this(kafkaProperties, monitoringProperties, (SslBundles) null);
    }

    private KafkaAdminReplayMonitor(KafkaProperties kafkaProperties,
                                    MonitoringProperties monitoringProperties,
                                    SslBundles sslBundles) {
        this.kafkaProperties = kafkaProperties;
        this.monitoringProperties = monitoringProperties;
        this.sslBundles = sslBundles;
    }

    @Override
    public KafkaReplayHealth inspect(boolean replayEnabled, long successCount, long failureCount) {
        String topic = monitoringProperties.getKafkaTopic();
        String group = monitoringProperties.getKafkaConsumerGroup();
        if (!replayEnabled) {
            return health(false, successCount, failureCount, topic, group, 0, 0, "DISABLED");
        }
        if (!monitoringProperties.isKafkaLagEnabled()
                || kafkaProperties.getBootstrapServers() == null
                || kafkaProperties.getBootstrapServers().isEmpty()) {
            return health(true, successCount, failureCount, topic, group, 0, 0, "UNKNOWN");
        }

        Duration timeout = effectiveTimeout();
        Map<String, Object> adminProperties = new LinkedHashMap<>(
                kafkaProperties.buildAdminProperties(sslBundles));
        adminProperties.putIfAbsent(AdminClientConfig.CLIENT_ID_CONFIG, "zhiguang-monitoring");
        adminProperties.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, timeout.toMillis());
        adminProperties.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, timeout.toMillis());
        Admin admin = null;
        try {
            admin = AdminClient.create(adminProperties);
            Map<String, org.apache.kafka.clients.admin.TopicDescription> descriptions =
                    admin.describeTopics(java.util.List.of(topic)).all()
                            .get(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
            org.apache.kafka.clients.admin.TopicDescription description = descriptions.get(topic);
            if (description == null) {
                return health(true, successCount, failureCount, topic, group, 0, 0, "UNKNOWN");
            }

            // 每个分区都必须有已提交 offset；否则 lag 无法代表完整回放进度，只能返回 UNKNOWN。
            Map<TopicPartition, OffsetAndMetadata> committed = admin.listConsumerGroupOffsets(group)
                    .partitionsToOffsetAndMetadata().get(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
            if (committed.isEmpty() || description.partitions().stream()
                    .map(partition -> new TopicPartition(topic, partition.partition()))
                    .anyMatch(partition -> !committed.containsKey(partition))) {
                return health(true, successCount, failureCount, topic, group,
                        description.partitions().size(), 0L, "UNKNOWN");
            }
            Map<TopicPartition, OffsetSpec> requests = new LinkedHashMap<>();
            for (var partition : description.partitions()) {
                requests.put(new TopicPartition(topic, partition.partition()), OffsetSpec.latest());
            }
            Map<TopicPartition, org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo> latest =
                    admin.listOffsets(requests).all().get(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
            long lag = 0L;
            for (var entry : latest.entrySet()) {
                long end = entry.getValue().offset();
                long current = committed.getOrDefault(entry.getKey(), new OffsetAndMetadata(0L)).offset();
                lag += Math.max(0L, end - current);
            }
            // 已记录的回放失败和消费者积压都表示灾备回放未处于可确认的就绪状态。
            String status = failureCount > 0 || lag > 0 ? "DEGRADED" : "READY";
            return health(true, successCount, failureCount, topic, group, requests.size(), lag, status);
        } catch (Exception ex) {
            // 监控失败不影响业务消费；外部依赖不可达时只暴露 UNKNOWN，避免误报为回放已完成。
            return health(true, successCount, failureCount, topic, group, 0, 0, "UNKNOWN");
        } finally {
            if (admin != null) {
                admin.close(Duration.ZERO);
            }
        }
    }

    private KafkaReplayHealth health(boolean enabled, long success, long failure,
                                     String topic, String group, int partitions, long lag, String status) {
        return new KafkaReplayHealth(enabled, success, failure, topic, group, partitions, lag, status);
    }

    private Duration effectiveTimeout() {
        Duration configured = monitoringProperties.getKafkaTimeout();
        if (configured == null || configured.isZero() || configured.isNegative()) {
            return Duration.ofSeconds(2);
        }
        return configured.compareTo(Duration.ofSeconds(10)) > 0
                ? Duration.ofSeconds(10) : configured;
    }
}
