package com.tongji.monitoring;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
/**
 * 为项目 HTTP 模块生成统一的请求计时器。
 *
 * <p>Spring MVC 的 http.server.requests 适合定位具体 URI；本过滤器按
 * /api/v1/{module} 额外记录模块级 Timer，使管理员可以直接比较 auth、relation、
 * knowposts 等模块的 QPS、P95 和 5xx 失败数。模块级 P95 使用真实请求样本计算，
 * 不用各 URI 的 P95 做近似相加。</p>
 */
@Component
public class ModuleRequestMetricsFilter extends OncePerRequestFilter {

    private static final String REQUEST_TIMER = "zhiguang.http.module.requests";
    private static final String FAILURE_COUNTER = "zhiguang.http.module.failures";

    private final MeterRegistry meterRegistry;

    public ModuleRequestMetricsFilter(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String module = moduleOf(request.getRequestURI(), request.getContextPath());
        if (module == null || "monitoring".equals(module)) {
            filterChain.doFilter(request, response);
            return;
        }

        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            filterChain.doFilter(request, response);
            if (response.getStatus() >= 500) {
                failureCounter(module).increment();
            }
        } catch (ServletException | IOException | RuntimeException ex) {
            failureCounter(module).increment();
            throw ex;
        } finally {
            sample.stop(requestTimer(module));
        }
    }

    private Timer requestTimer(String module) {
        return Timer.builder(REQUEST_TIMER)
                .tags("module", module)
                .publishPercentiles(0.95)
                .publishPercentileHistogram()
                .register(meterRegistry);
    }

    private Counter failureCounter(String module) {
        return Counter.builder(FAILURE_COUNTER)
                .tag("module", module)
                .register(meterRegistry);
    }

    private String moduleOf(String uri, String contextPath) {
        if (contextPath != null && !contextPath.isEmpty() && uri != null && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        if (uri == null || !uri.startsWith("/api/v1/")) {
            return null;
        }
        String remainder = uri.substring("/api/v1/".length());
        int slash = remainder.indexOf('/');
        String module = slash >= 0 ? remainder.substring(0, slash) : remainder;
        return module.isBlank() ? "root" : module;
    }
}
