package com.tongji.auth.service;

import com.tongji.auth.api.dto.PasswordResetRequest;
import com.tongji.auth.api.dto.SecurityEventResponse;
import com.tongji.auth.audit.LoginLogService;
import com.tongji.auth.config.AuthProperties;
import com.tongji.auth.model.IdentifierType;
import com.tongji.auth.model.SecurityEventType;
import com.tongji.auth.token.JwtService;
import com.tongji.auth.token.RefreshTokenStore;
import com.tongji.auth.token.TokenPair;
import com.tongji.auth.token.SecurityTimestampStore;
import com.tongji.auth.verification.VerificationCheckResult;
import com.tongji.auth.verification.VerificationCodeStatus;
import com.tongji.auth.verification.VerificationService;
import com.tongji.user.domain.User;
import com.tongji.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.lenient;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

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
        authService = new AuthService(
                userService, verificationService, passwordEncoder, jwtService,
                refreshTokenStore, loginLogService, new AuthProperties(), securityEventService,
                userSecurityLock, securityTimestampStore
        );
        lenient().when(userSecurityLock.withUserLock(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> ((UserSecurityLock.LockedAction<?>) invocation.getArgument(1)).execute());
        lenient().when(securityTimestampStore.getSecurityTimestampFresh(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(java.util.OptionalLong.empty());
    }

    @Test
    void resetPasswordInvalidatesAllExistingAccessAndRefreshTokens() {
        User user = User.builder().id(7L).email("user@example.com").build();
        PasswordResetRequest request = new PasswordResetRequest(
                IdentifierType.EMAIL, "user@example.com", "123456", "Password1"
        );
        when(userService.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(verificationService.verify(any(), eq("user@example.com"), eq("123456")))
                .thenReturn(new VerificationCheckResult(VerificationCodeStatus.SUCCESS, 1, 5));
        when(passwordEncoder.encode("Password1")).thenReturn("encoded");

        authService.resetPassword(request);

        verify(userService).updatePassword(user);
        verify(securityEventService).invalidateAllAccessTokens(7L, SecurityEventType.PASSWORD_RESET, null);
    }

    @Test
    void resetPasswordInvalidatesTokensBeforePersistingNewPassword() {
        User user = User.builder().id(7L).email("user@example.com").build();
        PasswordResetRequest request = new PasswordResetRequest(
                IdentifierType.EMAIL, "user@example.com", "123456", "Password1"
        );
        when(userService.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(verificationService.verify(any(), eq("user@example.com"), eq("123456")))
                .thenReturn(new VerificationCheckResult(VerificationCodeStatus.SUCCESS, 1, 5));
        when(passwordEncoder.encode("Password1")).thenReturn("encoded");

        authService.resetPassword(request);

        org.mockito.InOrder order = inOrder(securityEventService, userService);
        order.verify(securityEventService).invalidateAllAccessTokens(7L, SecurityEventType.PASSWORD_RESET, null);
        order.verify(userService).updatePassword(user);
    }

    @Test
    void resetPasswordDoesNotPersistNewPasswordWhenTokenInvalidationFails() {
        User user = User.builder().id(7L).email("user@example.com").build();
        PasswordResetRequest request = new PasswordResetRequest(
                IdentifierType.EMAIL, "user@example.com", "123456", "Password1"
        );
        when(userService.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(verificationService.verify(any(), eq("user@example.com"), eq("123456")))
                .thenReturn(new VerificationCheckResult(VerificationCodeStatus.SUCCESS, 1, 5));
        when(securityEventService.invalidateAllAccessTokens(7L, SecurityEventType.PASSWORD_RESET, null))
                .thenThrow(new IllegalStateException("redis unavailable"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> authService.resetPassword(request))
                .isInstanceOf(IllegalStateException.class);

        verify(userService, never()).updatePassword(any());
    }

    @Test
    void resetPasswordVerifiesCodeAndUpdatesPasswordWhileHoldingTheUserSecurityLock() {
        User staleUser = User.builder().id(7L).email("user@example.com").build();
        User currentUser = User.builder().id(7L).email("user@example.com").build();
        java.util.concurrent.atomic.AtomicBoolean lockHeld = new java.util.concurrent.atomic.AtomicBoolean();
        PasswordResetRequest request = new PasswordResetRequest(
                IdentifierType.EMAIL, "user@example.com", "123456", "Password1"
        );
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
        when(verificationService.verify(any(), eq("user@example.com"), eq("123456")))
                .thenAnswer(invocation -> {
                    assertThat(lockHeld.get()).isTrue();
                    return new VerificationCheckResult(VerificationCodeStatus.SUCCESS, 1, 5);
                });
        when(passwordEncoder.encode("Password1")).thenReturn("encoded");

        authService.resetPassword(request);

        verify(userService).updatePassword(currentUser);
    }

    @Test
    void compromisedReportStoresReplacementRefreshTokenAndReturnsEventTimestamp() {
        User user = User.builder().id(7L).build();
        TokenPair replacement = new TokenPair(
                "new-access", Instant.ofEpochSecond(1001), "new-refresh", Instant.ofEpochSecond(2000), "new-rt"
        );
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(securityEventService.reportCompromisedAndIssueReplacement(eq(user), eq("127.0.0.1")))
                .thenReturn(new SecurityEventTokenResult(100L, replacement));

        SecurityEventResponse response = authService.reportCompromised(7L, new com.tongji.auth.model.ClientInfo("127.0.0.1", "test"));

        assertThat(response.securityTimestamp()).isEqualTo(100L);
        assertThat(response.token().accessToken()).isEqualTo("new-access");
        verify(refreshTokenStore).storeToken(eq(7L), eq("new-rt"), any());
    }

    @Test
    void ordinaryLogoutOnlyRevokesCurrentRefreshTokenAndDoesNotCreateSecurityEvent() {
        org.springframework.security.oauth2.jwt.Jwt refreshJwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("refresh")
                .header("alg", "RS256")
                .claim("uid", 7L)
                .claim("token_type", "refresh")
                .claim("jti", "rt-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        when(jwtService.decode("refresh-token")).thenReturn(refreshJwt);
        when(jwtService.extractTokenType(refreshJwt)).thenReturn("refresh");
        when(jwtService.extractUserId(refreshJwt)).thenReturn(7L);
        when(jwtService.extractTokenId(refreshJwt)).thenReturn("rt-1");

        authService.logout("refresh-token");

        verify(refreshTokenStore).revokeToken(7L, "rt-1");
        verifyNoInteractions(securityEventService);
    }

    @Test
    void ordinaryLogoutRevokesRefreshTokenInsideUserSecurityLock() {
        org.springframework.security.oauth2.jwt.Jwt refreshJwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("refresh")
                .header("alg", "RS256")
                .claim("uid", 7L)
                .claim("token_type", "refresh")
                .claim("jti", "rt-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        when(jwtService.decode("refresh-token")).thenReturn(refreshJwt);
        when(jwtService.extractTokenType(refreshJwt)).thenReturn("refresh");
        when(jwtService.extractUserId(refreshJwt)).thenReturn(7L);
        when(jwtService.extractTokenId(refreshJwt)).thenReturn("rt-1");

        authService.logout("refresh-token");

        verify(userSecurityLock).withUserLock(eq(7L), any());
        verify(refreshTokenStore).revokeToken(7L, "rt-1");
    }
}
