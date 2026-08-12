package com.tongji.auth.security;

import com.tongji.auth.config.AuthProperties;
import com.tongji.auth.token.SecurityTimestampStore;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SecurityTimestampValidationFilterTest {

    @Mock
    private SecurityTimestampStore store;

    private AuthProperties properties;
    private SecurityTimestampValidationFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockFilterChain chain;

    @BeforeEach
    void setUp() {
        properties = new AuthProperties();
        filter = new SecurityTimestampValidationFilter(store, properties, new SimpleMeterRegistry());
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        chain = new MockFilterChain();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsTokenIssuedInSameSecondAsSecurityEvent() throws Exception {
        authenticate(7L, 100L);
        when(store.getSecurityTimestamp(7L)).thenReturn(OptionalLong.of(100L));

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void allowsTokenIssuedAfterSecurityEvent() throws Exception {
        authenticate(7L, 101L);
        when(store.getSecurityTimestamp(7L)).thenReturn(OptionalLong.of(100L));

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isSameAs(request);
    }

    @Test
    void rejectsRefreshTokenUsedAsBearerCredential() throws Exception {
        authenticate(7L, 101L, "refresh");

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(store);
    }

    @Test
    void skipsRedisWhenFeatureIsDisabled() throws Exception {
        properties.getSecurityTimestamp().setEnabled(false);
        authenticate(7L, 100L);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        verifyNoInteractions(store);
    }

    @Test
    void rejectsRefreshBearerEvenWhenSecurityTimestampFeatureIsDisabled() throws Exception {
        properties.getSecurityTimestamp().setEnabled(false);
        authenticate(7L, 100L, "refresh");

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(store);
    }

    @Test
    void failsOpenWhenRedisReadFailsByDefault() throws Exception {
        authenticate(7L, 100L);
        when(store.getSecurityTimestamp(7L)).thenThrow(new IllegalStateException("redis unavailable"));

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void failsClosedWhenConfiguredAndRedisReadFails() throws Exception {
        properties.getSecurityTimestamp().setFailClosed(true);
        authenticate(7L, 100L);
        when(store.getSecurityTimestamp(7L)).thenThrow(new IllegalStateException("redis unavailable"));

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
    }

    private void authenticate(long userId, long issuedAt) {
        authenticate(userId, issuedAt, "access");
    }

    private void authenticate(long userId, long issuedAt, String tokenType) {
        Jwt jwt = Jwt.withTokenValue("signed-token")
                .header("alg", "RS256")
                .claim("uid", userId)
                .claim("token_type", tokenType)
                .issuedAt(Instant.ofEpochSecond(issuedAt))
                .expiresAt(Instant.ofEpochSecond(issuedAt + 900))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }
}
