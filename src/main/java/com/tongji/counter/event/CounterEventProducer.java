package com.tongji.counter.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.monitoring.MonitoringMetrics;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;

import java.util.concurrent.CompletableFuture;

@Service
public class CounterEventProducer {
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final MonitoringMetrics metrics;

    public CounterEventProducer(KafkaTemplate<String, String> kafka,
                                ObjectMapper objectMapper,
                                MonitoringMetrics metrics) {
        this.kafka = kafka;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    public void publish(CounterEvent event) {
        try {
            String payload = objectMapper.writeValueAsString(event);
            CompletableFuture<SendResult<String, String>> future = kafka.send(CounterTopics.EVENTS, payload);
            metrics.increment("counter.kafka.publish",
                    "topic", CounterTopics.EVENTS,
                    "result", "accepted");
            // KafkaTemplate 返回只代表客户端已接收发送请求；必须等待 future 完成才能统计 broker ACK。
            if (future != null) {
                future.whenComplete((result, exception) -> metrics.increment("counter.kafka.publish",
                        "topic", CounterTopics.EVENTS,
                        "result", exception == null ? "ack_success" : "ack_failure"));
            }
        } catch (JsonProcessingException e) {
            metrics.increment("counter.kafka.publish",
                    "topic", CounterTopics.EVENTS,
                    "result", "serialize_failure");
        } catch (Exception e) {
            metrics.increment("counter.kafka.publish",
                    "topic", CounterTopics.EVENTS,
                    "result", "send_failure");
        }
    }
}
