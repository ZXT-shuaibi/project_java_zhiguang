package com.tongji.monitoring;

import java.util.Map;

/**
 * 单个 Micrometer 指标的管理员视图。
 * QPS 由 count 在监控系统中的时间窗口增量计算，P95 仅在计时器启用百分位统计时返回。
 */
public record MetricSummary(
        String name,
        Map<String, String> tags,
        long count,
        long failureCount,
        double qps,
        Double averageMillis,
        Double maxMillis,
        Double p95Millis
) {
}
