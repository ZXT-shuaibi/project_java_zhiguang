package com.tongji.relation.api;

import com.tongji.auth.token.JwtService;
import com.tongji.counter.service.UserCounterService;
import com.tongji.relation.service.RelationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.RedisCallback;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

@ExtendWith(MockitoExtension.class)
class RelationControllerTest {

    @Mock
    private RelationService relationService;
    @Mock
    private JwtService jwtService;
    @Mock
    private StringRedisTemplate redis;
    @Mock
    private UserCounterService userCounterService;

    @Test
    void missingSdsReturnsDegradedResponseAndOnlyRequestsAsyncRepair() {
        when(redis.execute(any(RedisCallback.class))).thenReturn(null);
        RelationController controller = new RelationController(
                relationService, jwtService, redis, userCounterService);

        Map<String, Long> response = controller.counter(42L);

        assertThat(response).containsOnly(
                Map.entry("followings", 0L),
                Map.entry("followers", 0L),
                Map.entry("posts", 0L),
                Map.entry("likedPosts", 0L),
                Map.entry("favedPosts", 0L));
        verify(userCounterService).requestRebuild(42L);
    }

    @Test
    void validSdsReturnsSnapshotAndRequestsBackgroundVerification() {
        when(redis.execute(any(RedisCallback.class))).thenReturn(new byte[20]);
        RelationController controller = new RelationController(
                relationService, jwtService, redis, userCounterService);

        Map<String, Long> response = controller.counter(42L);

        assertThat(response).containsOnly(
                Map.entry("followings", 0L),
                Map.entry("followers", 0L),
                Map.entry("posts", 0L),
                Map.entry("likedPosts", 0L),
                Map.entry("favedPosts", 0L));
        verify(userCounterService).requestVerification(42L);
    }

    @Test
    void redisReadFailureReturnsDegradedResponseAndRequestsRepair() {
        doThrow(new IllegalStateException("redis unavailable"))
                .when(redis).execute(any(RedisCallback.class));
        RelationController controller = new RelationController(
                relationService, jwtService, redis, userCounterService);

        Map<String, Long> response = controller.counter(42L);

        assertThat(response).containsOnly(
                Map.entry("followings", 0L),
                Map.entry("followers", 0L),
                Map.entry("posts", 0L),
                Map.entry("likedPosts", 0L),
                Map.entry("favedPosts", 0L));
        verify(userCounterService).requestRebuild(42L);
    }
}
