package com.tongji.auth.token;

import com.tongji.auth.config.AuthProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisSecurityTimestampStoreTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private RedisSecurityTimestampStore store;

    @BeforeEach
    void setUp() {
        AuthProperties properties = new AuthProperties();
        properties.getSecurityTimestamp().setTtlFactor(2);
        properties.getSecurityTimestamp().setBuffer(Duration.ofMinutes(5));
        store = new RedisSecurityTimestampStore(redisTemplate, properties);
    }

    @Test
    void recordsTimestampWithMonotonicLuaScriptAndCalculatedTtl() {
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), eq("100"), eq("2100")))
                .thenReturn("100");

        long effectiveTimestamp = store.recordSecurityEvent(42L, 100L);

        assertThat(effectiveTimestamp).isEqualTo(100L);
        ArgumentCaptor<DefaultRedisScript<String>> scriptCaptor = ArgumentCaptor.forClass(DefaultRedisScript.class);
        verify(redisTemplate).execute(scriptCaptor.capture(), eq(java.util.List.of("auth:sec:42")), eq("100"), eq("2100"));
        assertThat(scriptCaptor.getValue().getScriptAsString()).contains("tonumber(ARGV[1]) >= tonumber(cur)");
    }

    @Test
    void returnsEmptyWhenSecurityTimestampDoesNotExist() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("auth:sec:42")).thenReturn(null);

        assertThat(store.getSecurityTimestamp(42L)).isEmpty();
    }

    @Test
    void cachesTimestampForConfiguredLocalCacheDuration() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("auth:sec:42")).thenReturn("100");

        assertThat(store.getSecurityTimestamp(42L)).hasValue(100L);
        assertThat(store.getSecurityTimestamp(42L)).hasValue(100L);

        verify(valueOperations).get("auth:sec:42");
    }

    @Test
    void doesNotRepopulateOldLocalValueAfterSecurityEventInvalidatesCache() throws Exception {
        CountDownLatch redisReadStarted = new CountDownLatch(1);
        CountDownLatch allowRedisReadToReturn = new CountDownLatch(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("auth:sec:42")).thenAnswer(invocation -> {
            redisReadStarted.countDown();
            allowRedisReadToReturn.await(5, TimeUnit.SECONDS);
            return null;
        });
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), eq("100"), eq("2100")))
                .thenReturn("100");

        Thread reader = new Thread(() -> store.getSecurityTimestamp(42L));
        reader.start();
        assertThat(redisReadStarted.await(5, TimeUnit.SECONDS)).isTrue();
        store.recordSecurityEvent(42L, 100L);
        allowRedisReadToReturn.countDown();
        reader.join(5_000);

        when(valueOperations.get("auth:sec:42")).thenReturn("100");
        assertThat(store.getSecurityTimestamp(42L)).hasValue(100L);
    }
}
