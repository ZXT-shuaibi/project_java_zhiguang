package com.tongji.monitoring;

import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MonitoringSchedulerTest {

    @Test
    void samplesTheWholeProjectAndPublishesTheLatestSnapshot() {
        MonitoringService service = mock(MonitoringService.class);
        MonitoringSnapshotStore store = new MonitoringSnapshotStore();
        MonitoringSnapshot snapshot = mock(MonitoringSnapshot.class);
        when(service.snapshot()).thenReturn(snapshot);

        MonitoringScheduler scheduler = new MonitoringScheduler(service, store);
        scheduler.sample();

        verify(service).snapshot();
        verify(snapshot).generatedAt();
        org.assertj.core.api.Assertions.assertThat(store.latest()).containsSame(snapshot);
    }
}
