package com.tongji.monitoring;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MonitoringAccessServiceTest {

    @Test
    void allowsConfiguredAdministrator() {
        MonitoringProperties properties = new MonitoringProperties();
        properties.setAdminUserIds(Set.of(7L));

        assertThatCode(() -> new MonitoringAccessService(properties).requireAdministrator(7L))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsUserOutsideAdministratorWhitelist() {
        MonitoringProperties properties = new MonitoringProperties();
        properties.setAdminUserIds(Set.of(7L));

        assertThatThrownBy(() -> new MonitoringAccessService(properties).requireAdministrator(8L))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void rejectsAllUsersWhenWhitelistIsEmpty() {
        assertThatThrownBy(() -> new MonitoringAccessService(new MonitoringProperties()).requireAdministrator(7L))
                .isInstanceOf(AccessDeniedException.class);
    }
}
