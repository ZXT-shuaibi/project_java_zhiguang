package com.tongji.counter.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.monitoring.MonitoringMetrics;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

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
            kafka.send(CounterTopics.EVENTS, payload);
            metrics.increment("counter.kafka.publish",
                    "topic", CounterTopics.EVENTS,
                    "result", "success");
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
