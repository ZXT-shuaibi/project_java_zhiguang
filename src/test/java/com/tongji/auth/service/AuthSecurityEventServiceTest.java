package com.tongji.auth.service;

import com.tongji.auth.model.SecurityEventType;
import com.tongji.auth.token.JwtService;
import com.tongji.auth.token.RefreshTokenStore;
import com.tongji.auth.token.SecurityTimestampStore;
import com.tongji.auth.token.TokenPair;
import com.tongji.user.domain.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthSecurityEventServiceTest {

    @Mock
    private SecurityTimestampStore securityTimestampStore;
    @Mock
    private RefreshTokenStore refreshTokenStore;
    @Mock
    private JwtService jwtService;
    @Mock
    private UserSecurityLock userSecurityLock;

    private AuthSecurityEventService securityEventService;

    @BeforeEach
    void setUp() {
        securityEventService = new AuthSecurityEventService(
                securityTimestampStore,
                refreshTokenStore,
                jwtService,
                userSecurityLock,
                Clock.fixed(Instant.ofEpochSecond(100), java.time.ZoneOffset.UTC)
        );
        when(userSecurityLock.withUserLock(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> ((UserSecurityLock.LockedAction<?>) invocation.getArgument(1)).execute());
    }

    @Test
    void invalidatesAccessAndRefreshTokensUsingSingleSecurityEventTimestamp() {
        when(securityTimestampStore.recordSecurityEvent(7L, 100L)).thenReturn(100L);

        long timestamp = securityEventService.invalidateAllAccessTokens(7L, SecurityEventType.LOGOUT_ALL, "127.0.0.1");

        assertThat(timestamp).isEqualTo(100L);
        verify(refreshTokenStore).revokeAll(7L);
        verify(securityTimestampStore).invalidateLocalCache(7L);
    }

    @Test
    void compromisedReportIssuesReplacementTokenStrictlyAfterSecurityTimestamp() {
        User user = User.builder().id(7L).build();
        TokenPair expected = new TokenPair("access", Instant.ofEpochSecond(1001), "refresh", Instant.ofEpochSecond(2000), "rt");
        when(securityTimestampStore.recordSecurityEvent(7L, 100L)).thenReturn(100L);
        when(jwtService.issueTokenPair(eq(user), eq(Instant.ofEpochSecond(101L)))).thenReturn(expected);

        SecurityEventTokenResult replacement = securityEventService.reportCompromisedAndIssueReplacement(user, "127.0.0.1");

        assertThat(replacement.securityTimestamp()).isEqualTo(100L);
        assertThat(replacement.tokenPair()).isSameAs(expected);
        verify(refreshTokenStore).revokeAll(7L);
        verify(jwtService).issueTokenPair(user, Instant.ofEpochSecond(101L));
    }
}
