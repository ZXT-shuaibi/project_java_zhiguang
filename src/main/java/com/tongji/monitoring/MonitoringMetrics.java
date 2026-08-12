package com.tongji.monitoring;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

@Component
public class MonitoringMetrics {

    private static final String PREFIX = "zhiguang.";

    private final MeterRegistry meterRegistry;

    public MonitoringMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    public void increment(String name, String... tags) {
        meterRegistry.counter(PREFIX + name, tags).increment();
    }

    public <T> T record(String name, Supplier<T> supplier, String... tags) {
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            return supplier.get();
        } finally {
            sample.stop(meterRegistry.timer(PREFIX + name, tags));
        }
    }

    public void record(String name, Runnable runnable, String... tags) {
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            runnable.run();
        } finally {
            sample.stop(meterRegistry.timer(PREFIX + name, tags));
        }
    }
}
