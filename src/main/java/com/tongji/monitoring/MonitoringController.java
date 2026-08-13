package com.tongji.monitoring;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/monitoring")
public class MonitoringController {

    private final MonitoringService monitoringService;
    private final MonitoringAccessService monitoringAccessService;
    private final MonitoringSnapshotStore snapshotStore;

    public MonitoringController(MonitoringService monitoringService,
                                MonitoringAccessService monitoringAccessService,
                                MonitoringSnapshotStore snapshotStore) {
        this.monitoringService = monitoringService;
        this.monitoringAccessService = monitoringAccessService;
        this.snapshotStore = snapshotStore;
    }

    MonitoringController(MonitoringService monitoringService,
                         MonitoringAccessService monitoringAccessService) {
        this(monitoringService, monitoringAccessService, new MonitoringSnapshotStore());
    }

    @GetMapping("/snapshot")
    public MonitoringSnapshot snapshot(@AuthenticationPrincipal Jwt jwt) {
        if (jwt == null) {
            throw new AccessDeniedException("Monitoring endpoint requires administrator access");
        }
        monitoringAccessService.requireAdministrator(extractUserId(jwt));
        return snapshotStore.currentOr(monitoringService::snapshot);
    }

    @GetMapping("/status")
    public MonitoringRuntimeStatus status(@AuthenticationPrincipal Jwt jwt) {
        if (jwt == null) {
            throw new AccessDeniedException("Monitoring endpoint requires administrator access");
        }
        monitoringAccessService.requireAdministrator(extractUserId(jwt));
        return snapshotStore.status();
    }

    private long extractUserId(Jwt jwt) {
        Object value = jwt.getClaim("uid");
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException ex) {
                throw new AccessDeniedException("Invalid user id in token");
            }
        }
        throw new AccessDeniedException("Invalid user id in token");
    }
}
