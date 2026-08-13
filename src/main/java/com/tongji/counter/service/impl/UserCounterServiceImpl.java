package com.tongji.counter.service.impl;

import com.tongji.counter.schema.UserCounterKeys;
import com.tongji.counter.service.CounterService;
import com.tongji.counter.service.UserCounterService;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.relation.mapper.RelationMapper;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadLocalRandom;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * 用户维度计数服务实现。
 *
 * <p>读取接口只调用 {@link #requestRebuild(long)} 投递修复；数据库聚合、Redis 去重、退避和分布式锁
 * 均在后台线程中执行。增量脚本会同时推进 generation，重建发布时据此拒绝覆盖期间的新增量。</p>
 */
@Slf4j
@Service
public class UserCounterServiceImpl implements UserCounterService {
    private static final int SCHEMA_LEN = 5;
    private static final int FIELD_SIZE = 4;
    private static final int SDS_LENGTH = SCHEMA_LEN * FIELD_SIZE;
    private static final int POST_BATCH_SIZE = 200;
    private static final Duration VERIFICATION_INTERVAL = Duration.ofMinutes(5);

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> incrementScript;
    private final DefaultRedisScript<Long> publishScript;
    private final DefaultRedisScript<Long> releaseInflightScript;
    private final DefaultRedisScript<Long> backoffScript;
    private final KnowPostMapper knowPostMapper;
    private final CounterService counterService;
    private final RelationMapper relationMapper;
    private final RedissonClient redisson;
    private final Executor rebuildExecutor;
    private final Set<Long> locallyQueuedUsers = ConcurrentHashMap.newKeySet();
    private final Set<Long> locallyVerifyingUsers = ConcurrentHashMap.newKeySet();
    private final Cache<Long, Boolean> localVerificationWindow = Caffeine.newBuilder()
            .expireAfterWrite(VERIFICATION_INTERVAL)
            .maximumSize(100_000)
            .build();

    @Value("${user-counter.rebuild.inflight-ttl:5m}")
    private Duration inflightTtl = Duration.ofMinutes(5);
    @Value("${user-counter.rebuild.backoff.base:2s}")
    private Duration backoffBase = Duration.ofSeconds(2);
    @Value("${user-counter.rebuild.backoff.max:1m}")
    private Duration backoffMax = Duration.ofMinutes(1);

    public UserCounterServiceImpl(StringRedisTemplate redis,
                                  KnowPostMapper knowPostMapper,
                                  CounterService counterService,
                                  RelationMapper relationMapper,
                                  RedissonClient redisson,
                                  @Qualifier("userCounterRebuildExecutor") Executor rebuildExecutor) {
        this.redis = redis;
        this.knowPostMapper = knowPostMapper;
        this.counterService = counterService;
        this.relationMapper = relationMapper;
        this.redisson = redisson;
        this.rebuildExecutor = rebuildExecutor;
        this.incrementScript = script(INCREMENT_FIELD_LUA);
        this.publishScript = script(PUBLISH_IF_GENERATION_MATCHES_LUA);
        this.releaseInflightScript = script(COMPARE_AND_DELETE_LUA);
        this.backoffScript = script(ESCALATE_BACKOFF_LUA);
    }

    /** 增量更新关注数。 */
    @Override
    public void incrementFollowings(long userId, int delta) {
        increment(userId, 1, delta);
    }

    /** 增量更新粉丝数。 */
    @Override
    public void incrementFollowers(long userId, int delta) {
        increment(userId, 2, delta);
    }

    /** 增量更新发文数。 */
    @Override
    public void incrementPosts(long userId, int delta) {
        increment(userId, 3, delta);
    }

    /** 增量更新作者收到的点赞数。 */
    @Override
    public void incrementLikesReceived(long userId, int delta) {
        increment(userId, 4, delta);
    }

    /** 增量更新作者收到的收藏数。 */
    @Override
    public void incrementFavsReceived(long userId, int delta) {
        increment(userId, 5, delta);
    }

    /**
     * 本地集合只用于合并同一 JVM 内的重复请求。它不访问远端依赖，故不会阻塞读取请求；跨实例去重放在
     * worker 内完成，避免 Redis 故障变成读取接口故障。
     */
    @Override
    public void requestRebuild(long userId) {
        if (!locallyQueuedUsers.add(userId)) {
            return;
        }
        try {
            rebuildExecutor.execute(() -> {
                try {
                    rebuildInWorker(userId);
                } finally {
                    locallyQueuedUsers.remove(userId);
                }
            });
        } catch (RejectedExecutionException ex) {
            locallyQueuedUsers.remove(userId);
            log.warn("用户计数重建线程池已满，丢弃本次请求，userId={}", userId);
        }
    }

    /**
     * 正常 SDS 命中后的低频后台校验。本地集合让请求线程只做 O(1) 操作，Redis 限流和 DB 查询都留在 worker。
     */
    @Override
    public void requestVerification(long userId) {
        if (localVerificationWindow.asMap().putIfAbsent(userId, Boolean.TRUE) != null) {
            return;
        }
        if (!locallyVerifyingUsers.add(userId)) {
            return;
        }
        try {
            rebuildExecutor.execute(() -> {
                try {
                    verifyInWorker(userId);
                } finally {
                    locallyVerifyingUsers.remove(userId);
                }
            });
        } catch (RejectedExecutionException ex) {
            locallyVerifyingUsers.remove(userId);
            localVerificationWindow.invalidate(userId);
            log.warn("用户计数校验线程池已满，丢弃本次请求，userId={}", userId);
        }
    }

    private void increment(long userId, int index, int delta) {
        redis.execute(incrementScript,
                List.of(UserCounterKeys.sdsKey(userId), UserCounterKeys.generationKey(userId)),
                String.valueOf(index), String.valueOf(delta), String.valueOf(SDS_LENGTH));
    }

    private void rebuildInWorker(long userId) {
        String token = UUID.randomUUID().toString();
        String inflightKey = UserCounterKeys.inflightKey(userId);
        try {
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(inflightKey, token, inflightTtl))) {
                return;
            }
            if (inBackoff(userId)) {
                return;
            }

            RLock lock = redisson.getLock(UserCounterKeys.lockKey(userId));
            boolean locked = false;
            try {
                // 不传 lease，交由 Redisson watchdog 续租，防止慢重建时锁失效并发执行。
                locked = lock.tryLock(0, TimeUnit.MILLISECONDS);
                if (!locked || inBackoff(userId)) {
                    return;
                }
                boolean published = rebuildAndPublish(userId);
                if (!published) {
                    // generation 冲突说明快照已过期；在同一受锁 worker 内重试一次。
                    published = rebuildAndPublish(userId);
                }
                if (!published) {
                    redis.opsForValue().set("ucnt:rebuild:dirty:" + userId, "1", Duration.ofMinutes(5));
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                escalateBackoff(userId);
            } catch (Exception ex) {
                escalateBackoff(userId);
                log.warn("用户计数后台重建失败，userId={}", userId, ex);
            } finally {
                if (locked) {
                    try {
                        lock.unlock();
                    } catch (Exception ex) {
                        log.warn("用户计数重建锁释放失败，userId={}", userId, ex);
                    }
                }
            }
        } catch (Exception ex) {
            // 调度层 Redis 故障仅影响本次后台修复，不能向请求线程传播。
            log.warn("用户计数后台重建调度失败，userId={}", userId, ex);
        } finally {
            try {
                redis.execute(releaseInflightScript, List.of(inflightKey), token);
            } catch (Exception ex) {
                log.warn("用户计数重建在途键释放失败，userId={}", userId, ex);
            }
        }
    }

    private void verifyInWorker(long userId) {
        String checkKey = "ucnt:check:" + userId;
        try {
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(checkKey, "1", Duration.ofMinutes(5)))) {
                return;
            }
            if (Boolean.TRUE.equals(redis.hasKey("ucnt:rebuild:dirty:" + userId))) {
                requestRebuild(userId);
                return;
            }
            Integer following = null;
            Integer followers = null;
            try {
                following = relationMapper.countFollowingActive(userId);
            } catch (Exception ex) {
                log.warn("用户计数校验读取关注数失败，userId={}", userId, ex);
            }
            try {
                followers = relationMapper.countFollowerActive(userId);
            } catch (Exception ex) {
                log.warn("用户计数校验读取粉丝数失败，userId={}", userId, ex);
            }
            if (following == null || followers == null) {
                redis.delete(checkKey);
                localVerificationWindow.invalidate(userId);
                return;
            }
            // 显式指定回调类型，消除 RedisTemplate 对 RedisCallback 与 SessionCallback 的重载歧义。
            byte[] raw = redis.execute((org.springframework.data.redis.core.RedisCallback<byte[]>) connection ->
                    connection.stringCommands().get(
                            UserCounterKeys.sdsKey(userId).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            if (raw == null || raw.length != SDS_LENGTH
                    || read32be(raw, 0) != following.longValue()
                    || read32be(raw, FIELD_SIZE) != followers.longValue()) {
                requestRebuild(userId);
            }
        } catch (Exception ex) {
            try {
                redis.delete(checkKey);
            } catch (Exception ignored) {
                // Redis 故障时无法清理标记，依赖 TTL 自动释放。
            }
            localVerificationWindow.invalidate(userId);
            log.warn("用户计数后台校验失败，userId={}", userId, ex);
        }
    }

    /**
     * 从数据库和位图事实层构造完整快照。generation 在发布前后未变化才允许覆盖，避免丢失重建期间已经
     * 落入 Redis 的增量。跨数据库与 Redis 的事件最终一致边界不在这里伪装成强一致。
     */
    private boolean rebuildAndPublish(long userId) {
        String expectedGeneration = redis.opsForValue().get(UserCounterKeys.generationKey(userId));
        if (expectedGeneration == null) {
            expectedGeneration = "0";
        }

        byte[] snapshot = new byte[SDS_LENGTH];
        write32be(snapshot, 0, relationMapper.countFollowingActive(userId));
        write32be(snapshot, FIELD_SIZE, relationMapper.countFollowerActive(userId));

        long posts = 0;
        long likes = 0;
        long favs = 0;
        long afterId = 0;
        while (true) {
            List<Long> postIds = knowPostMapper.listMyPublishedIdsAfter(userId, afterId, POST_BATCH_SIZE);
            if (postIds == null || postIds.isEmpty()) {
                break;
            }
            for (Long postId : postIds) {
                if (postId == null) {
                    continue;
                }
                String id = String.valueOf(postId);
                posts++;
                likes += counterService.countBitmapFacts("like", "knowpost", id);
                favs += counterService.countBitmapFacts("fav", "knowpost", id);
                afterId = postId;
            }
            if (postIds.size() < POST_BATCH_SIZE) {
                break;
            }
        }
        write32be(snapshot, FIELD_SIZE * 2, posts);
        write32be(snapshot, FIELD_SIZE * 3, likes);
        write32be(snapshot, FIELD_SIZE * 4, favs);

        Object[] publishArgs = new Object[1 + snapshot.length];
        publishArgs[0] = expectedGeneration;
        for (int i = 0; i < snapshot.length; i++) {
            publishArgs[i + 1] = String.valueOf(snapshot[i] & 0xFF);
        }
        Long published = redis.execute(publishScript,
                List.of(UserCounterKeys.sdsKey(userId), UserCounterKeys.generationKey(userId)), publishArgs);
        if (Long.valueOf(1L).equals(published)) {
            resetBackoff(userId);
            redis.delete("ucnt:rebuild:dirty:" + userId);
            return true;
        } else {
            // 有增量穿过重建窗口；调用方会在当前 worker 内重试，并在失败后保留 dirty 标记。
            log.debug("用户计数 generation 已变化，放弃过期重建快照，userId={}", userId);
            return false;
        }
    }

    private boolean inBackoff(long userId) {
        String state = redis.opsForValue().get(UserCounterKeys.backoffKey(userId));
        if (state == null) {
            return false;
        }
        int delimiter = state.indexOf(':');
        if (delimiter < 0) {
            return false;
        }
        try {
            return System.currentTimeMillis() < Long.parseLong(state.substring(delimiter + 1));
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private void escalateBackoff(long userId) {
        long baseMillis = Math.max(1, backoffBase.toMillis());
        long maxMillis = Math.max(baseMillis, backoffMax.toMillis());
        int jitterPermille = ThreadLocalRandom.current().nextInt(500, 1501);
        redis.execute(backoffScript, List.of(UserCounterKeys.backoffKey(userId)),
                String.valueOf(System.currentTimeMillis()), String.valueOf(baseMillis),
                String.valueOf(maxMillis), String.valueOf(jitterPermille));
    }

    private void resetBackoff(long userId) {
        redis.delete(UserCounterKeys.backoffKey(userId));
    }

    private static DefaultRedisScript<Long> script(String source) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setResultType(Long.class);
        script.setScriptText(source);
        return script;
    }

    private static void write32be(byte[] buffer, int offset, long value) {
        long n = Math.max(0, Math.min(value, 0xFFFF_FFFFL));
        buffer[offset] = (byte) (n >>> 24);
        buffer[offset + 1] = (byte) (n >>> 16);
        buffer[offset + 2] = (byte) (n >>> 8);
        buffer[offset + 3] = (byte) n;
    }

    private static long read32be(byte[] buffer, int offset) {
        long value = 0L;
        for (int i = 0; i < FIELD_SIZE; i++) {
            value = (value << 8) | (buffer[offset + i] & 0xFFL);
        }
        return value;
    }

    private static final String INCREMENT_FIELD_LUA = """
            local sdsKey = KEYS[1]
            local generationKey = KEYS[2]
            local idx = tonumber(ARGV[1])
            local delta = tonumber(ARGV[2])
            local expectedLength = tonumber(ARGV[3])
            local cnt = redis.call('GET', sdsKey)
            if not cnt or string.len(cnt) ~= expectedLength then
              cnt = string.rep(string.char(0), expectedLength)
            end
            local off = (idx - 1) * 4
            local b = {string.byte(cnt, off + 1, off + 4)}
            local value = 0
            for i = 1, 4 do value = value * 256 + b[i] end
            value = math.max(0, value + delta)
            local encoded = {}
            for i = 4, 1, -1 do encoded[i] = value % 256; value = math.floor(value / 256) end
            cnt = string.sub(cnt, 1, off) .. string.char(unpack(encoded)) .. string.sub(cnt, off + 5)
            redis.call('SET', sdsKey, cnt)
            redis.call('INCR', generationKey)
            return 1
            """;

    private static final String PUBLISH_IF_GENERATION_MATCHES_LUA = """
            local expected = ARGV[1]
            local current = redis.call('GET', KEYS[2]) or '0'
            if current ~= expected then return 0 end
            local bytes = {}
            for i = 2, 21 do bytes[i - 1] = tonumber(ARGV[i]) end
            redis.call('SET', KEYS[1], string.char(unpack(bytes)))
            return 1
            """;

    private static final String COMPARE_AND_DELETE_LUA = """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """;

    private static final String ESCALATE_BACKOFF_LUA = """
            local state = redis.call('GET', KEYS[1])
            local exp = 0
            if state then
              local delimiter = string.find(state, ':')
              if delimiter then exp = tonumber(string.sub(state, 1, delimiter - 1)) or 0 end
            end
            exp = math.min(exp + 1, 10)
            local delay = math.min(tonumber(ARGV[2]) * (2 ^ exp), tonumber(ARGV[3]))
            delay = math.floor(delay * tonumber(ARGV[4]) / 1000)
            local until = tonumber(ARGV[1]) + delay
            redis.call('SET', KEYS[1], exp .. ':' .. until, 'PX', delay + 1000)
            return until
            """;
}
