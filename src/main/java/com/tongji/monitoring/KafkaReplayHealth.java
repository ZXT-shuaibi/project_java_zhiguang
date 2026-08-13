package com.tongji.monitoring;

/** 灾备回放消费者、Kafka topic 以及消费者组积压状态。 */
public record KafkaReplayHealth(
        boolean enabled,
        long successCount,
        long failureCount,
        String topic,
        String consumerGroup,
        int partitionCount,
        long lag,
        String status
) {
}
