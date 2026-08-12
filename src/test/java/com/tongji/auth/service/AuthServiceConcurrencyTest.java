package com.tongji.auth.service;

import com.tongji.auth.api.dto.TokenRefreshRequest;
import com.tongji.auth.api.dto.LoginRequest;
import com.tongji.auth.audit.LoginLogService;
import com.tongji.auth.config.AuthProperties;
import com.tongji.auth.model.ClientInfo;
import com.tongji.auth.model.IdentifierType;
import com.tongji.auth.token.JwtService;
import com.tongji.auth.token.RefreshTokenStore;
import com.tongji.auth.token.SecurityTimestampStore;
import com.tongji.auth.verification.VerificationService;
import com.tongji.common.exception.BusinessException;
import com.tongji.user.service.UserService;
import com.tongji.user.domain.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.OptionalLong;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class AuthServiceConcurrencyTest {

    @Mock private UserService userService;
    @Mock private VerificationService verificationService;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtService jwtService;
    @Mock private RefreshTokenStore refreshTokenStore;
    @Mock private LoginLogService loginLogService;
    @Mock private AuthSecurityEventService securityEventService;
    @Mock private UserSecurityLock userSecurityLock;
    @Mock private SecurityTimestampStore securityTimestampStore;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(userService, verificationService, passwordEncoder, jwtService,
                refreshTokenStore, loginLogService, new AuthProperties(), securityEventService,
                userSecurityLock, securityTimestampStore,
                java.time.Clock.fixed(Instant.ofEpochSecond(100L), java.time.ZoneOffset.UTC));
        lenient().when(userSecurityLock.withUserLock(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> ((UserSecurityLock.LockedAction<?>) invocation.getArgument(1)).execute());
    }

    @Test
    void refreshRejectsTokenIssuedAtOrBeforeLatestSecurityTimestampInsideUserLock() {
        Jwt refresh = Jwt.withTokenValue("refresh")
                .header("alg", "RS256")
                .claim("uid", 7L)
                .claim("token_type", "refresh")
                .claim("jti", "rt-1")
                .issuedAt(Instant.ofEpochSecond(100))
                .expiresAt(Instant.ofEpochSecond(1000))
                .build();
        when(jwtService.decode("refresh-token")).thenReturn(refresh);
        when(jwtService.extractTokenType(refresh)).thenReturn("refresh");
        when(jwtService.extractUserId(refresh)).thenReturn(7L);
        when(jwtService.extractTokenId(refresh)).thenReturn("rt-1");
        when(refreshTokenStore.isTokenValid(7L, "rt-1")).thenReturn(true);
        when(securityTimestampStore.getSecurityTimestampFresh(7L)).thenReturn(OptionalLong.of(100L));

        assertThatThrownBy(() -> authService.refresh(new TokenRefreshRequest("refresh-token")))
                .isInstanceOf(BusinessException.class);

        verifyNoInteractions(userService);
    }

    @Test
    void loginIssuesAccessTokenStrictlyAfterSameSecondSecurityEvent() {
        User user = User.builder().id(7L).email("user@example.com").passwordHash("hash").build();
        when(userService.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("Password1", "hash")).thenReturn(true);
        when(securityTimestampStore.getSecurityTimestampFresh(7L)).thenReturn(OptionalLong.of(100L));
        when(jwtService.issueTokenPair(eq(user), eq(Instant.ofEpochSecond(101L))))
                .thenReturn(new com.tongji.auth.token.TokenPair("access", Instant.ofEpochSecond(1001), "refresh", Instant.ofEpochSecond(2000), "rt"));

        authService.login(new LoginRequest(IdentifierType.EMAIL, "user@example.com", null, "Password1"),
                new ClientInfo("127.0.0.1", "test"));

        verify(jwtService).issueTokenPair(user, Instant.ofEpochSecond(101L));
    }

    @Test
    void loginReReadsAndValidatesPasswordWhileHoldingTheUserSecurityLock() {
        User staleUser = User.builder().id(7L).email("user@example.com").passwordHash("old-hash").build();
        User currentUser = User.builder().id(7L).email("user@example.com").passwordHash("new-hash").build();
        java.util.concurrent.atomic.AtomicBoolean lockHeld = new java.util.concurrent.atomic.AtomicBoolean();
        when(userService.findByEmail("user@example.com")).thenReturn(Optional.of(staleUser));
        when(userService.findById(7L)).thenReturn(Optional.of(currentUser));
        doAnswer(invocation -> {
                    lockHeld.set(true);
                    try {
                        return invocation.getArgument(1, UserSecurityLock.LockedAction.class).execute();
                    } finally {
                        lockHeld.set(false);
                    }
                }).when(userSecurityLock).withUserLock(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any());
        when(passwordEncoder.matches("Password1", "new-hash")).thenAnswer(invocation -> {
            assertThat(lockHeld.get()).isTrue();
            return false;
        });

        assertThatThrownBy(() -> authService.login(
                new LoginRequest(IdentifierType.EMAIL, "user@example.com", null, "Password1"),
                new ClientInfo("127.0.0.1", "test")
        )).isInstanceOf(BusinessException.class);

        verify(passwordEncoder).matches("Password1", "new-hash");
        verifyNoInteractions(jwtService, refreshTokenStore);
    }

    @Test
    void loginDoesNotReadSecurityTimestampWhenFeatureIsDisabled() {
        AuthProperties properties = new AuthProperties();
        properties.getSecurityTimestamp().setEnabled(false);
        authService = new AuthService(userService, verificationService, passwordEncoder, jwtService,
                refreshTokenStore, loginLogService, properties, securityEventService,
                userSecurityLock, securityTimestampStore,
                java.time.Clock.fixed(Instant.ofEpochSecond(100L), java.time.ZoneOffset.UTC));
        User user = User.builder().id(7L).email("user@example.com").passwordHash("hash").build();
        when(userService.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("Password1", "hash")).thenReturn(true);
        when(jwtService.issueTokenPair(eq(user), eq(Instant.ofEpochSecond(100L))))
                .thenReturn(new com.tongji.auth.token.TokenPair("access", Instant.ofEpochSecond(1001), "refresh", Instant.ofEpochSecond(2000), "rt"));

        authService.login(new LoginRequest(IdentifierType.EMAIL, "user@example.com", null, "Password1"),
                new ClientInfo("127.0.0.1", "test"));

        verifyNoInteractions(securityTimestampStore);
    }

    @Test
    void refreshContinuesWhenSecurityTimestampReadFailsInFailOpenMode() {
        Jwt refresh = Jwt.withTokenValue("refresh")
                .header("alg", "RS256")
                .claim("uid", 7L)
                .claim("token_type", "refresh")
                .claim("jti", "rt-1")
                .issuedAt(Instant.ofEpochSecond(100))
                .expiresAt(Instant.ofEpochSecond(1000))
                .build();
        User user = User.builder().id(7L).build();
        com.tongji.auth.token.TokenPair successor = new com.tongji.auth.token.TokenPair(
                "access", Instant.ofEpochSecond(1001), "next-refresh", Instant.ofEpochSecond(2000), "rt-2"
        );
        when(jwtService.decode("refresh-token")).thenReturn(refresh);
        when(jwtService.extractTokenType(refresh)).thenReturn("refresh");
        when(jwtService.extractUserId(refresh)).thenReturn(7L);
        when(jwtService.extractTokenId(refresh)).thenReturn("rt-1");
        when(refreshTokenStore.isTokenValid(7L, "rt-1")).thenReturn(true);
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(securityTimestampStore.getSecurityTimestampFresh(7L))
                .thenThrow(new IllegalStateException("redis unavailable"));
        when(jwtService.issueTokenPair(eq(user), eq(Instant.ofEpochSecond(100L)))).thenReturn(successor);

        authService.refresh(new TokenRefreshRequest("refresh-token"));

        verify(refreshTokenStore).revokeToken(7L, "rt-1");
        verify(refreshTokenStore).storeToken(eq(7L), eq("rt-2"), any());
    }
}
