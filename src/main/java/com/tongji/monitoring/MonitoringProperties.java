package com.tongji.monitoring;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "monitoring")
@Data
public class MonitoringProperties {
    private boolean replayEnabled;
}
