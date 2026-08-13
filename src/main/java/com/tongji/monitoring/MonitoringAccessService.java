package com.tongji.monitoring;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * 监控接口访问控制：项目当前 JWT 未包含角色声明，
 * 因此以受配置管理的用户 ID 白名单作为管理员边界。
 */
@Service
public class MonitoringAccessService {

    private final MonitoringProperties properties;

    public MonitoringAccessService(MonitoringProperties properties) {
        this.properties = properties;
    }

    public void requireAdministrator(long userId) {
        if (!properties.getAdminUserIds().contains(userId)) {
            throw new AccessDeniedException("Monitoring endpoint requires administrator access");
        }
    }
}
