package com.tongji.monitoring;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class ModuleRequestMetricsFilterTest {

    @Test
    void recordsModuleTimerAndFailureForServerError() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ModuleRequestMetricsFilter filter = new ModuleRequestMetricsFilter(registry);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (ignoredRequest, currentResponse) ->
                ((MockHttpServletResponse) currentResponse).setStatus(503));

        assertThat(registry.timer("zhiguang.http.module.requests", "module", "auth").count()).isEqualTo(1L);
        assertThat(registry.counter("zhiguang.http.module.failures", "module", "auth").count()).isEqualTo(1.0d);
    }

    @Test
    void ignoresRequestsOutsideVersionedApi() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ModuleRequestMetricsFilter filter = new ModuleRequestMetricsFilter(registry);

        filter.doFilter(new MockHttpServletRequest("GET", "/actuator/health"),
                new MockHttpServletResponse(), (ignoredRequest, ignoredResponse) -> { });

        assertThat(registry.getMeters()).isEmpty();
    }

    @Test
    void ignoresMonitoringEndpointToAvoidPollutingBusinessModuleMetrics() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ModuleRequestMetricsFilter filter = new ModuleRequestMetricsFilter(registry);

        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/monitoring/snapshot"),
                new MockHttpServletResponse(), (ignoredRequest, ignoredResponse) -> { });

        assertThat(registry.getMeters()).isEmpty();
    }

    @Test
    void extractsModuleAfterApplicationContextPath() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ModuleRequestMetricsFilter filter = new ModuleRequestMetricsFilter(registry);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/zhiguang/api/v1/relation/status");
        request.setContextPath("/zhiguang");

        filter.doFilter(request, new MockHttpServletResponse(),
                (ignoredRequest, ignoredResponse) -> { });

        assertThat(registry.timer("zhiguang.http.module.requests", "module", "relation").count())
                .isEqualTo(1L);
    }
}
