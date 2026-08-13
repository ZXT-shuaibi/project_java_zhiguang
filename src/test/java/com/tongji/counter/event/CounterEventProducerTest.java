package com.tongji.counter.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.monitoring.MonitoringMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CounterEventProducerTest {

    @Test
    void publishSeparatesAcceptedFromBrokerAcknowledgement() throws Exception {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        ObjectMapper objectMapper = mock(ObjectMapper.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CounterEventProducer producer = new CounterEventProducer(kafka, objectMapper, new MonitoringMetrics(registry));
        CounterEvent event = CounterEvent.of("knowpost", "1", "like", 1, 42L, 1);

        when(objectMapper.writeValueAsString(event)).thenReturn("{\"ok\":true}");
        when(kafka.send(CounterTopics.EVENTS, "{\"ok\":true}"))
                .thenReturn(CompletableFuture.completedFuture((SendResult<String, String>) null));

        producer.publish(event);

        verify(kafka).send(CounterTopics.EVENTS, "{\"ok\":true}");
        assertThat(registry.counter("zhiguang.counter.kafka.publish",
                "topic", CounterTopics.EVENTS,
                "result", "accepted").count()).isEqualTo(1.0);
        assertThat(registry.counter("zhiguang.counter.kafka.publish",
                "topic", CounterTopics.EVENTS,
                "result", "ack_success").count()).isEqualTo(1.0);
    }

    @Test
    void publishRecordsBrokerAcknowledgementFailureSeparately() throws Exception {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        ObjectMapper objectMapper = mock(ObjectMapper.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CounterEventProducer producer = new CounterEventProducer(kafka, objectMapper, new MonitoringMetrics(registry));
        CounterEvent event = CounterEvent.of("knowpost", "1", "like", 1, 42L, 1);
        CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new IllegalStateException("broker unavailable"));

        when(objectMapper.writeValueAsString(event)).thenReturn("{\"ok\":true}");
        when(kafka.send(CounterTopics.EVENTS, "{\"ok\":true}"))
                .thenReturn(failed);

        producer.publish(event);

        assertThat(registry.counter("zhiguang.counter.kafka.publish",
                "topic", CounterTopics.EVENTS,
                "result", "accepted").count()).isEqualTo(1.0);
        assertThat(registry.counter("zhiguang.counter.kafka.publish",
                "topic", CounterTopics.EVENTS,
                "result", "ack_failure").count()).isEqualTo(1.0);
    }

    @Test
    void publishRecordsSerializeFailureMetric() throws Exception {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        ObjectMapper objectMapper = mock(ObjectMapper.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CounterEventProducer producer = new CounterEventProducer(kafka, objectMapper, new MonitoringMetrics(registry));

        when(objectMapper.writeValueAsString(any())).thenThrow(new JsonProcessingException("bad") {});

        producer.publish(CounterEvent.of("knowpost", "1", "like", 1, 42L, 1));

        assertThat(registry.counter("zhiguang.counter.kafka.publish",
                "topic", CounterTopics.EVENTS,
                "result", "serialize_failure").count()).isEqualTo(1.0);
    }
}
