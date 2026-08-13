package com.tongji.monitoring;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MonitoringAlertStoreTest {

    @Test
    void marksDegradedSnapshotActiveAndHealthySnapshotResolved() {
        MonitoringAlertStore store = new MonitoringAlertStore();
        Instant first = Instant.parse("2026-08-13T00:00:00Z");
        Instant second = first.plusSeconds(30);

        store.reconcile(snapshot("DEGRADED", "DEGRADED", first));
        assertThat(store.list()).extracting(MonitoringAlert::status)
                .containsOnly("ACTIVE");
        assertThat(store.activeCount()).isEqualTo(2L);

        store.reconcile(snapshot("HEALTHY", "HEALTHY", second));
        assertThat(store.list()).extracting(MonitoringAlert::status)
                .containsOnly("RESOLVED");
        assertThat(store.list()).allSatisfy(alert ->
                assertThat(alert.occurrences()).isEqualTo(1L));
    }

    private MonitoringSnapshot snapshot(String overall, String bitmap, Instant at) {
        return new MonitoringSnapshot(
                "zhiguang", at, 0L, 0L, false, false, overall, "HEALTHY",
                new BitmapHealth(1L, 1L, 0L, 0L, 0L, false, bitmap),
                new KafkaReplayHealth(false, 0L, 0L, "counter-events", "counter-rebuild", 0, 0L,
                        "DISABLED"),
                List.of(), List.of());
    }
}
