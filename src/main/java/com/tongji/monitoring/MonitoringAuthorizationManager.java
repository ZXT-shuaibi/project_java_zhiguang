package com.tongji.monitoring;

import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * 将监控管理员白名单复用于 Actuator metrics 端点。
 * health/info 仍由 SecurityConfig 按公开健康检查策略处理。
 */
@Component
public class MonitoringAuthorizationManager implements AuthorizationManager<RequestAuthorizationContext> {

    private final MonitoringAccessService accessService;

    public MonitoringAuthorizationManager(MonitoringAccessService accessService) {
        this.accessService = accessService;
    }

    @Override
    public AuthorizationDecision check(Supplier<Authentication> authentication,
                                       RequestAuthorizationContext context) {
        Authentication current = authentication.get();
        if (current == null || !(current.getPrincipal() instanceof Jwt jwt)) {
            return new AuthorizationDecision(false);
        }
        try {
            accessService.requireAdministrator(extractUserId(jwt));
            return new AuthorizationDecision(true);
        } catch (RuntimeException ex) {
            return new AuthorizationDecision(false);
        }
    }

    private long extractUserId(Jwt jwt) {
        Object value = jwt.getClaim("uid");
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            return Long.parseLong(text);
        }
        throw new IllegalArgumentException("Invalid user id in token");
    }
}
