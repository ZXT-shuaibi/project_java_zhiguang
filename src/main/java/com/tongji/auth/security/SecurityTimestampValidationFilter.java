package com.tongji.auth.security;

import com.tongji.auth.config.AuthProperties;
import com.tongji.auth.token.SecurityTimestampStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.OptionalLong;

/**
 * 在 JWT 已完成签名和有效期验证后，按用户安全时间戳使旧 Access Token 立即失效。
 *
 * <p>JWT 的 {@code iat} 受 RS256 非对称签名保护，客户端不能篡改；部署环境必须
 * 保持 NTP 时钟同步。比较采用秒级 {@code iat <= T}，同秒边界按安全优先拒绝。</p>
 */
@Slf4j
@Component
public class SecurityTimestampValidationFilter extends OncePerRequestFilter {

    private final SecurityTimestampStore securityTimestampStore;
    private final AuthProperties properties;
    private final Counter rejectedCounter;
    private final Counter redisReadErrorCounter;

    public SecurityTimestampValidationFilter(
            SecurityTimestampStore securityTimestampStore,
            AuthProperties properties,
            MeterRegistry meterRegistry
    ) {
        this.securityTimestampStore = securityTimestampStore;
        this.properties = properties;
        this.rejectedCounter = Counter.builder("auth.security_timestamp.rejected")
                .description("被安全时间戳拒绝的 Access Token 数量")
                .register(meterRegistry);
        this.redisReadErrorCounter = Counter.builder("auth.security_timestamp.redis_read_error")
                .description("安全时间戳 Redis 读取错误数量")
                .register(meterRegistry);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
            filterChain.doFilter(request, response);
            return;
        }

        Jwt jwt = jwtAuthentication.getToken();
        if (!"access".equals(jwt.getClaimAsString("token_type"))) {
            reject(response, "Bearer 凭证必须为 Access token");
            return;
        }

        // 功能开关仅控制 Redis 安全时间戳校验；资源端始终只能接受 Access Token。
        if (!properties.getSecurityTimestamp().isEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        Long userId = extractUserId(jwt);
        Instant issuedAt = jwt.getIssuedAt();
        if (userId == null || issuedAt == null) {
            reject(response, "Access token 缺少必要安全声明");
            return;
        }

        try {
            OptionalLong timestamp = securityTimestampStore.getSecurityTimestamp(userId);
            if (timestamp.isPresent() && issuedAt.getEpochSecond() <= timestamp.getAsLong()) {
                reject(response, "Access token 已失效");
                return;
            }
        } catch (RuntimeException ex) {
            redisReadErrorCounter.increment();
            log.warn("读取 Access Token 安全时间戳失败，userId={}，failClosed={}，异常类型={}", userId,
                    properties.getSecurityTimestamp().isFailClosed(), ex.getClass().getSimpleName());
            if (properties.getSecurityTimestamp().isFailClosed()) {
                reject(response, "认证服务暂时不可用");
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, String message) throws IOException {
        rejectedCounter.increment();
        SecurityContextHolder.clearContext();
        response.sendError(HttpServletResponse.SC_UNAUTHORIZED, message);
    }

    private Long extractUserId(Jwt jwt) {
        Object claim = jwt.getClaim("uid");
        if (claim instanceof Number number) {
            return number.longValue();
        }
        if (claim instanceof String value) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
