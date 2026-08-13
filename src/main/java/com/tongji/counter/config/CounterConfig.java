package com.tongji.counter.config;

import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 计数模块配置：启用调度与 Kafka，并提供字符串模板。
 */
@Configuration
@EnableScheduling // 启用 @Scheduled 定时任务（计数聚合刷写）
@EnableKafka // 启用 Kafka（计数事件生产与消费）
public class CounterConfig {

    @Value("${user-counter.rebuild.pool.core:2}")
    private int rebuildCore;
    @Value("${user-counter.rebuild.pool.max:4}")
    private int rebuildMax;
    @Value("${user-counter.rebuild.pool.queue-capacity:100}")
    private int rebuildQueueCapacity;

    @Bean
    public ProducerFactory<String, String> stringProducerFactory(KafkaProperties properties,
                                                                  ObjectProvider<SslBundles> sslBundles) {
        // 未启用 TLS 时没有 SslBundles Bean；Spring Boot 的重载 API 接受 null 并保留原有属性构建行为。
        var props = properties.buildProducerProperties(sslBundles.getIfAvailable());
        return new DefaultKafkaProducerFactory<>(props, new StringSerializer(), new StringSerializer()); // 统一字符串序列化
    }

    @Bean
    public KafkaTemplate<String, String> stringKafkaTemplate(ProducerFactory<String, String> pf) {
        return new KafkaTemplate<>(pf);
    }
    /**
     * 用户维度计数重建专用线程池。拒绝任务由调用方吞并，绝不使用 CallerRunsPolicy 占用请求线程。
     */
    @Bean(name = "userCounterRebuildExecutor")
    public ThreadPoolTaskExecutor userCounterRebuildExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(rebuildCore);
        executor.setMaxPoolSize(rebuildMax);
        executor.setQueueCapacity(rebuildQueueCapacity);
        executor.setKeepAliveSeconds(30);
        executor.setThreadNamePrefix("UserCounterRebuild-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);
        executor.initialize();
        return executor;
    }
}
