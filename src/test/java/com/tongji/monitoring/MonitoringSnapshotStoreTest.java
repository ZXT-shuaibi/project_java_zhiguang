package com.tongji.monitoring;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class MonitoringSnapshotStoreTest {

    @Test
    void returnsAutomaticallyPublishedSnapshotWithoutRefreshingTheSource() {
        MonitoringSnapshotStore store = new MonitoringSnapshotStore();
        MonitoringSnapshot snapshot = snapshot("HEALTHY");
        store.publish(snapshot);

        MonitoringSnapshot result = store.currentOr(() -> {
            throw new AssertionError("source should not be refreshed");
        });

        assertThat(result).isSameAs(snapshot);
        assertThat(store.status().sampleCount()).isEqualTo(1L);
        assertThat(store.status().lastSampledAt()).isEqualTo(snapshot.generatedAt());
        assertThat(store.status().snapshotAvailable()).isTrue();
    }

    @Test
    void takesOneImmediateSampleWhenAutomaticSamplingHasNotRunYet() {
        MonitoringSnapshotStore store = new MonitoringSnapshotStore();
        MonitoringSnapshot snapshot = snapshot("DEGRADED");

        MonitoringSnapshot result = store.currentOr(() -> snapshot);

        assertThat(result).isSameAs(snapshot);
        assertThat(store.status().sampleCount()).isEqualTo(1L);
        assertThat(store.status().snapshotAvailable()).isTrue();
    }

    @Test
    void doesNotPublishNullSnapshots() {
        MonitoringSnapshotStore store = new MonitoringSnapshotStore();
        MonitoringSnapshot source = mock(MonitoringSnapshot.class);

        store.publish(null);
        assertThat(store.latest()).isEmpty();
        assertThat(store.currentOr(() -> source)).isSameAs(source);
        verify(source).generatedAt();
    }

    private static MonitoringSnapshot snapshot(String status) {
        return new MonitoringSnapshot(
                "zhiguang", Instant.parse("2026-08-13T00:00:00Z"), 1, 1,
                false, false, status, "HEALTHY",
                new BitmapHealth(1, 1, 1, 0, 0, false, "HEALTHY"),
                new KafkaReplayHealth(false, 0, 0, "counter-events", "counter-rebuild", 0, 0, "DISABLED"),
                List.of(), List.of());
    }
}
