package com.tongji.auth.service;

import com.tongji.auth.model.SecurityEventType;
import com.tongji.auth.token.JwtService;
import com.tongji.auth.token.RefreshTokenStore;
import com.tongji.auth.token.SecurityTimestampStore;
import com.tongji.auth.token.TokenPair;
import com.tongji.user.domain.User;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;

/**
 * 聚合处理使用户全部会话失效的安全事件。
 *
 * <p>每次事件先以 Redis Lua 写入单调安全时间戳，再撤销全部 refresh token 并失效
 * 本实例缓存。审计日志只记录用户、事件、时间戳和来源 IP，不记录任何 JWT 原文。</p>
 */
@Slf4j
@Service
public class AuthSecurityEventService {

    private final SecurityTimestampStore securityTimestampStore;
    private final RefreshTokenStore refreshTokenStore;
    private final JwtService jwtService;
    private final UserSecurityLock userSecurityLock;
    private final Clock clock;

    @Autowired
    public AuthSecurityEventService(
            SecurityTimestampStore securityTimestampStore,
            RefreshTokenStore refreshTokenStore,
            JwtService jwtService,
            UserSecurityLock userSecurityLock
    ) {
        this(securityTimestampStore, refreshTokenStore, jwtService, userSecurityLock, Clock.systemUTC());
    }

    AuthSecurityEventService(
            SecurityTimestampStore securityTimestampStore,
            RefreshTokenStore refreshTokenStore,
            JwtService jwtService,
            UserSecurityLock userSecurityLock,
            Clock clock
    ) {
        this.securityTimestampStore = securityTimestampStore;
        this.refreshTokenStore = refreshTokenStore;
        this.jwtService = jwtService;
        this.userSecurityLock = userSecurityLock;
        this.clock = clock;
    }

    /**
     * 写入安全时间戳并撤销用户全部 refresh token。
     *
     * @param userId 用户 ID。
     * @param type 安全事件类型。
     * @param ip 请求来源 IP，可为空。
     * @return 最终生效的单调安全时间戳。
     */
    public long invalidateAllAccessTokens(long userId, SecurityEventType type, String ip) {
        return userSecurityLock.withUserLock(userId, () -> {
            long requestedTimestamp = Instant.now(clock).getEpochSecond();
            long effectiveTimestamp = securityTimestampStore.recordSecurityEvent(userId, requestedTimestamp);
            refreshTokenStore.revokeAll(userId);
            securityTimestampStore.invalidateLocalCache(userId);
            log.info("认证安全事件：userId={}，type={}，timestamp={}，ip={}", userId, type, effectiveTimestamp, maskIp(ip));
            return effectiveTimestamp;
        });
    }

    /**
     * 记录被盗号上报并返回一对不会被同一事件误杀的新令牌。
     *
     * @param user 用户实体。
     * @param ip 请求来源 IP。
     * @return 安全时间戳与新令牌对；调用方负责将 refresh token 写回白名单。
     */
    public SecurityEventTokenResult reportCompromisedAndIssueReplacement(User user, String ip) {
        return userSecurityLock.withUserLock(user.getId(), () -> {
            long timestamp = invalidateAllAccessTokens(user.getId(), SecurityEventType.COMPROMISED_REPORT, ip);
            Instant replacementIssuedAt = Instant.ofEpochSecond(timestamp + 1);
            return new SecurityEventTokenResult(timestamp, jwtService.issueTokenPair(user, replacementIssuedAt));
        });
    }

    private static String maskIp(String ip) {
        if (ip == null || ip.isBlank()) {
            return "unknown";
        }
        int separator = ip.lastIndexOf('.');
        return separator > 0 ? ip.substring(0, separator) + ".*" : "masked";
    }
}
