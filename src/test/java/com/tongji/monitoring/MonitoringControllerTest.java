package com.tongji.monitoring;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class MonitoringControllerTest {

    @Test
    void rejectsMissingJwtAsForbiddenInsteadOfThrowingNullPointerException() {
        MonitoringController controller = controllerWithAdministrator(7L);

        assertThatThrownBy(() -> controller.snapshot(null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void rejectsNonNumericUidAsForbiddenInsteadOfReturningServerError() {
        MonitoringController controller = controllerWithAdministrator(7L);
        Jwt jwt = new Jwt("token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), Map.of("uid", "invalid"));

        assertThatThrownBy(() -> controller.snapshot(jwt))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void returnsSamplingRuntimeStatusToConfiguredAdministrator() {
        MonitoringProperties properties = new MonitoringProperties();
        properties.setAdminUserIds(java.util.Set.of(7L));
        MonitoringSnapshotStore store = new MonitoringSnapshotStore();
        MonitoringController controller = new MonitoringController(
                mock(MonitoringService.class), new MonitoringAccessService(properties), store);
        Jwt jwt = new Jwt("token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), Map.of("uid", 7L));

        MonitoringRuntimeStatus status = controller.status(jwt);

        assertThat(status.enabled()).isTrue();
        assertThat(status.snapshotAvailable()).isFalse();
        assertThat(status.sampleCount()).isZero();
    }

    @Test
    void returnsAlertsOnlyToConfiguredAdministrator() {
        MonitoringProperties properties = new MonitoringProperties();
        properties.setAdminUserIds(java.util.Set.of(7L));
        MonitoringAlertStore alerts = new MonitoringAlertStore();
        MonitoringController controller = new MonitoringController(
                mock(MonitoringService.class), new MonitoringAccessService(properties),
                new MonitoringSnapshotStore(), alerts);
        Jwt jwt = new Jwt("token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), Map.of("uid", 7L));

        assertThat(controller.alerts(jwt)).isEmpty();
    }

    private MonitoringController controllerWithAdministrator(long userId) {
        MonitoringProperties properties = new MonitoringProperties();
        properties.setAdminUserIds(java.util.Set.of(userId));
        return new MonitoringController(mock(MonitoringService.class), new MonitoringAccessService(properties));
    }
}
