package com.tongji.monitoring;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MonitoringAuthorizationManagerTest {

    @Test
    void grantsActuatorMetricsToConfiguredAdministrator() {
        MonitoringProperties properties = new MonitoringProperties();
        properties.setAdminUserIds(Set.of(7L));
        MonitoringAuthorizationManager manager = new MonitoringAuthorizationManager(
                new MonitoringAccessService(properties));

        var decision = manager.check(() -> administratorAuthentication(7L), mock(RequestAuthorizationContext.class));

        assertThat(decision).isNotNull();
        assertThat(decision.isGranted()).isTrue();
    }

    @Test
    void deniesActuatorMetricsToNonAdministrator() {
        MonitoringProperties properties = new MonitoringProperties();
        properties.setAdminUserIds(Set.of(7L));
        MonitoringAuthorizationManager manager = new MonitoringAuthorizationManager(
                new MonitoringAccessService(properties));

        var decision = manager.check(() -> administratorAuthentication(8L), mock(RequestAuthorizationContext.class));

        assertThat(decision).isNotNull();
        assertThat(decision.isGranted()).isFalse();
    }

    private Authentication administratorAuthentication(long userId) {
        Jwt jwt = new Jwt("token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), Map.of("uid", userId));
        return new JwtAuthenticationToken(jwt, List.of());
    }
}
