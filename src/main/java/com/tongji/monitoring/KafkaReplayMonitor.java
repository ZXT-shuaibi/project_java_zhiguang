package com.tongji.monitoring;

/** 读取 Kafka 灾备回放 topic 和消费者组状态的边界。 */
@FunctionalInterface
public interface KafkaReplayMonitor {

    KafkaReplayHealth inspect(boolean replayEnabled, long successCount, long failureCount);
}
