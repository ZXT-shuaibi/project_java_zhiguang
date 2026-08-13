package com.tongji.monitoring;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

@RestController
@RequestMapping("/api/v1/monitoring")
public class MonitoringController {

    private final MonitoringService monitoringService;
    private final MonitoringAccessService monitoringAccessService;
    private final MonitoringSnapshotStore snapshotStore;
    private final MonitoringAlertStore alertStore;

    @Autowired
    public MonitoringController(MonitoringService monitoringService,
                                MonitoringAccessService monitoringAccessService,
                                MonitoringSnapshotStore snapshotStore,
                                MonitoringAlertStore alertStore) {
        this.monitoringService = monitoringService;
        this.monitoringAccessService = monitoringAccessService;
        this.snapshotStore = snapshotStore;
        this.alertStore = alertStore;
    }

    MonitoringController(MonitoringService monitoringService,
                         MonitoringAccessService monitoringAccessService) {
        this.monitoringService = monitoringService;
        this.monitoringAccessService = monitoringAccessService;
        this.snapshotStore = new MonitoringSnapshotStore();
        this.alertStore = new MonitoringAlertStore();
    }

    MonitoringController(MonitoringService monitoringService,
                         MonitoringAccessService monitoringAccessService,
                         MonitoringSnapshotStore snapshotStore) {
        this.monitoringService = monitoringService;
        this.monitoringAccessService = monitoringAccessService;
        this.snapshotStore = snapshotStore;
        this.alertStore = new MonitoringAlertStore();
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

    @GetMapping("/alerts")
    public List<MonitoringAlert> alerts(@AuthenticationPrincipal Jwt jwt) {
        if (jwt == null) {
            throw new AccessDeniedException("Monitoring endpoint requires administrator access");
        }
        monitoringAccessService.requireAdministrator(extractUserId(jwt));
        return alertStore.list();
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
