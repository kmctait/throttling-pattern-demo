package com.example.throttlingdemo.model;

import java.util.List;

public record MetricsSnapshot(
        int inFlight,
        int capacity,
        int queueDepth,
        int queueCapacity,
        double utilizationPercent,
        double queueUtilizationPercent,
        long accepted,
        long rejected,
        long completed,
        long degraded,
        long deferred,
        long rateLimited,
        long capacityRejected,
        long queueRejected,
        long loadShed,
        long timeouts,
        long failed,
        double averageLatencyMs,
        long maxLatencyMs,
        List<TenantMetrics> tenants) {
}
