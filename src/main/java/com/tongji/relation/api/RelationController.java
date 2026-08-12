package com.tongji.relation.api;

import com.tongji.auth.token.JwtService;
import com.tongji.counter.service.UserCounterService;
import com.tongji.profile.api.dto.ProfileResponse;
import com.tongji.relation.service.RelationService;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 关系接口控制器，用户计数读取仅承担一次 Redis GET 和后台修复投递。 */
@RestController
@RequestMapping("/api/v1/relation")
public class RelationController {
    private final RelationService relationService;
    private final JwtService jwtService;
    private final StringRedisTemplate redis;
    private final UserCounterService userCounterService;

    public RelationController(RelationService relationService, JwtService jwtService,
                              StringRedisTemplate redis, UserCounterService userCounterService) {
        this.relationService = relationService;
        this.jwtService = jwtService;
        this.redis = redis;
        this.userCounterService = userCounterService;
    }

    @PostMapping("/follow")
    public boolean follow(@RequestParam("toUserId") long toUserId, @AuthenticationPrincipal Jwt jwt) {
        return relationService.follow(jwtService.extractUserId(jwt), toUserId);
    }

    @PostMapping("/unfollow")
    public boolean unfollow(@RequestParam("toUserId") long toUserId, @AuthenticationPrincipal Jwt jwt) {
        return relationService.unfollow(jwtService.extractUserId(jwt), toUserId);
    }

    @GetMapping("/status")
    public Map<String, Boolean> status(@RequestParam("toUserId") long toUserId, @AuthenticationPrincipal Jwt jwt) {
        return relationService.relationStatus(jwtService.extractUserId(jwt), toUserId);
    }

    @GetMapping("/following")
    public List<ProfileResponse> following(@RequestParam("userId") long userId,
                                           @RequestParam(value = "limit", defaultValue = "20") int limit,
                                           @RequestParam(value = "offset", defaultValue = "0") int offset,
                                           @RequestParam(value = "cursor", required = false) Long cursor) {
        return relationService.followingProfiles(userId, Math.min(Math.max(limit, 1), 100), Math.max(offset, 0), cursor);
    }

    @GetMapping("/followers")
    public List<ProfileResponse> followers(@RequestParam("userId") long userId,
                                           @RequestParam(value = "limit", defaultValue = "20") int limit,
                                           @RequestParam(value = "offset", defaultValue = "0") int offset,
                                           @RequestParam(value = "cursor", required = false) Long cursor) {
        return relationService.followersProfiles(userId, Math.min(Math.max(limit, 1), 100), Math.max(offset, 0), cursor);
    }

    /**
     * 计数正常命中只解析本次 Redis GET。缺失或未知 schema 时返回降级值并异步请求重建，
     * 不在请求线程执行数据库 COUNT、Redis 写入、退避检查或分布式锁。
     */
    @GetMapping("/counter")
    public Map<String, Long> counter(@RequestParam("userId") long userId) {
        byte[] raw;
        try {
            raw = redis.execute((RedisCallback<byte[]>) connection ->
                    connection.stringCommands().get(("ucnt:" + userId).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ignored) {
            userCounterService.requestRebuild(userId);
            return zeros();
        }
        if (raw == null || raw.length != 20) {
            userCounterService.requestRebuild(userId);
            return zeros();
        }
        Map<String, Long> result = new LinkedHashMap<>();
        result.put("followings", read32be(raw, 0));
        result.put("followers", read32be(raw, 4));
        result.put("posts", read32be(raw, 8));
        result.put("likedPosts", read32be(raw, 12));
        result.put("favedPosts", read32be(raw, 16));
        userCounterService.requestVerification(userId);
        return result;
    }

    private static Map<String, Long> zeros() {
        Map<String, Long> result = new LinkedHashMap<>();
        result.put("followings", 0L);
        result.put("followers", 0L);
        result.put("posts", 0L);
        result.put("likedPosts", 0L);
        result.put("favedPosts", 0L);
        return result;
    }

    private static long read32be(byte[] raw, int offset) {
        long value = 0L;
        for (int i = 0; i < 4; i++) {
            value = (value << 8) | (raw[offset + i] & 0xFFL);
        }
        return value;
    }
}
