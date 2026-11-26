package com.example.throttlingdemo.service;

import com.example.throttlingdemo.core.ThrottleOutcome;
import com.example.throttlingdemo.model.MetricsSnapshot;
import com.example.throttlingdemo.model.TenantMetrics;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

@Component
public class ThrottleMetrics {

    private final LongAdder accepted = new LongAdder();
    private final LongAdder completed = new LongAdder();
    private final LongAdder degraded = new LongAdder();
    private final LongAdder deferred = new LongAdder();
    private final LongAdder rateLimited = new LongAdder();
    private final LongAdder capacityRejected = new LongAdder();
    private final LongAdder queueRejected = new LongAdder();
    private final LongAdder loadShed = new LongAdder();
    private final LongAdder timeouts = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final LongAdder totalLatencyMs = new LongAdder();
    private final LongAccumulator maxLatencyMs = new LongAccumulator(Long::max, 0L);

    private final Map<String, Counters> tenants = new ConcurrentHashMap<>();

    public void accepted(String tenant) {
        accepted.increment();
        counters(tenant).accepted.increment();
    }

    public void degraded(String tenant) {
        degraded.increment();
        counters(tenant).degraded.increment();
    }

    public void deferred(String tenant) {
        deferred.increment();
        counters(tenant).deferred.increment();
    }

    public void rejected(String tenant, ThrottleOutcome outcome) {
        switch (outcome) {
            case RATE_LIMITED -> rateLimited.increment();
            case CAPACITY_REJECTED -> capacityRejected.increment();
            case QUEUE_REJECTED -> queueRejected.increment();
            case LOAD_SHED -> loadShed.increment();
            case TIMEOUT -> timeouts.increment();
            default -> {
                // Other outcomes are not throttling rejections.
            }
        }
        counters(tenant).rejected.increment();
    }

    public void completed(String tenant, long latencyMs) {
        completed.increment();
        totalLatencyMs.add(latencyMs);
        maxLatencyMs.accumulate(latencyMs);
        counters(tenant).completed.increment();
    }

    public void failed(String tenant) {
        failed.increment();
        counters(tenant).failed.increment();
    }

    public MetricsSnapshot snapshot(int inFlight, int capacity, int queueDepth, int queueCapacity) {
        long completedCount = completed.sum();
        long rejectedCount = rateLimited.sum() + capacityRejected.sum() + queueRejected.sum()
                + loadShed.sum() + timeouts.sum();
        double averageLatency = completedCount == 0
                ? 0
                : (double) totalLatencyMs.sum() / completedCount;

        List<TenantMetrics> perTenant = tenants.entrySet().stream()
                .sorted(Comparator.comparing(Map.Entry::getKey))
                .map(entry -> new TenantMetrics(
                        entry.getKey(),
                        entry.getValue().accepted.sum(),
                        entry.getValue().rejected.sum(),
                        entry.getValue().completed.sum(),
                        entry.getValue().degraded.sum(),
                        entry.getValue().deferred.sum()))
                .toList();

        double queueUtilization = queueCapacity <= 0
                ? (queueDepth > 0 ? 100.0 : 0.0)
                : Math.min(100.0, queueDepth * 100.0 / queueCapacity);

        return new MetricsSnapshot(
                inFlight,
                capacity,
                queueDepth,
                queueCapacity,
                Math.min(100.0, capacity == 0 ? 100.0 : inFlight * 100.0 / capacity),
                queueUtilization,
                accepted.sum(),
                rejectedCount,
                completedCount,
                degraded.sum(),
                deferred.sum(),
                rateLimited.sum(),
                capacityRejected.sum(),
                queueRejected.sum(),
                loadShed.sum(),
                timeouts.sum(),
                failed.sum(),
                averageLatency,
                maxLatencyMs.get(),
                perTenant);
    }

    private Counters counters(String tenant) {
        return tenants.computeIfAbsent(tenant, key -> new Counters());
    }

    private static final class Counters {
        private final LongAdder accepted = new LongAdder();
        private final LongAdder rejected = new LongAdder();
        private final LongAdder completed = new LongAdder();
        private final LongAdder degraded = new LongAdder();
        private final LongAdder deferred = new LongAdder();
        private final LongAdder failed = new LongAdder();
    }
}
