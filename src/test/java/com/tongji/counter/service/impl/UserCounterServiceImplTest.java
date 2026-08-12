package com.tongji.counter.service.impl;

import com.tongji.counter.service.CounterService;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.relation.mapper.RelationMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class UserCounterServiceImplTest {

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private KnowPostMapper knowPostMapper;
    @Mock
    private CounterService counterService;
    @Mock
    private RelationMapper relationMapper;

    @Test
    void rebuildRequestIsLocallyDeduplicatedBeforeWorkerRuns() {
        List<Runnable> submittedTasks = new ArrayList<>();
        Executor executor = submittedTasks::add;
        UserCounterServiceImpl service = new UserCounterServiceImpl(
                redis, knowPostMapper, counterService, relationMapper, null, executor);

        service.requestRebuild(42L);
        service.requestRebuild(42L);

        assertThat(submittedTasks).hasSize(1);
        verifyNoInteractions(redis, knowPostMapper, counterService, relationMapper);
    }
}
