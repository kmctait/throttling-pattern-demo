package com.example.throttlingdemo.service;

import com.example.throttlingdemo.config.ThrottlingProperties;
import com.example.throttlingdemo.core.ConcurrencyGate;
import com.example.throttlingdemo.core.Priority;
import com.example.throttlingdemo.core.ThrottleMode;
import com.example.throttlingdemo.core.ThrottleOutcome;
import com.example.throttlingdemo.core.TokenBucketRateLimiter;
import com.example.throttlingdemo.model.AdminConfig;
import com.example.throttlingdemo.model.JobAccepted;
import com.example.throttlingdemo.model.JobView;
import com.example.throttlingdemo.model.MetricsSnapshot;
import com.example.throttlingdemo.model.ReportResponse;
import com.example.throttlingdemo.model.SystemLimits;
import com.example.throttlingdemo.model.TenantLimit;
import com.example.throttlingdemo.model.TenantLimitRequest;
import com.example.throttlingdemo.model.ThrottleError;
import com.example.throttlingdemo.model.ThrottleEvent;
import com.example.throttlingdemo.model.ThrottleResult;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Core throttling engine.
 *
 * <p>Admission control combines three signals: a per-tenant token bucket, a
 * resizable concurrency gate, and the deferred queue depth. The selected mode
 * decides what happens when a limit is reached: reject, block briefly, defer,
 * or degrade to a cheaper response.</p>
 */
@Service
public class ThrottlingService {

    private static final Logger log = LoggerFactory.getLogger(ThrottlingService.class);
    private static final int MIN_UNITS = 1;
    private static final int MAX_UNITS = 5;

    private final ReportGenerator reportGenerator;
    private final JobStore jobStore;
    private final ThrottleMetrics metrics;
    private final EventLog eventLog;
    private final TokenBucketRateLimiter rateLimiter;
    private final ConcurrencyGate gate;
    private final PriorityBlockingQueue<DeferredJob> deferQueue = new PriorityBlockingQueue<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicReference<SystemLimits> systemLimits;
    private final Thread dispatcher;
    private volatile boolean running = true;

    public ThrottlingService(
            ThrottlingProperties properties,
            ReportGenerator reportGenerator,
            JobStore jobStore,
            ThrottleMetrics metrics,
            EventLog eventLog) {

        SystemLimits initial = new SystemLimits(
                properties.maxConcurrent(),
                properties.maxQueue(),
                properties.softLimitPercent(),
                properties.maxWaitMs(),
                properties.baseWorkMs(),
                properties.degradedWorkMs());
        validateSystemLimits(initial);

        Map<String, ThrottlingProperties.Tenant> configuredTenants =
                properties.tenants() == null ? Map.of() : properties.tenants();
        if (configuredTenants.isEmpty()) {
            throw new IllegalArgumentException("At least one tenant must be configured");
        }

        Map<String, TenantLimit> tenantLimits = new LinkedHashMap<>();
        configuredTenants.forEach((tenantId, tenant) -> {
            validateTenantLimit(tenant.capacity(), tenant.refillPerSecond());
            tenantLimits.put(tenantId,
                    new TenantLimit(tenantId, tenant.capacity(), tenant.refillPerSecond()));
        });

        this.reportGenerator = reportGenerator;
        this.jobStore = jobStore;
        this.metrics = metrics;
        this.eventLog = eventLog;
        this.systemLimits = new AtomicReference<>(initial);
        this.gate = new ConcurrencyGate(initial.maxConcurrent());
        this.rateLimiter = new TokenBucketRateLimiter(tenantLimits);
        this.dispatcher = new Thread(this::dispatchLoop, "deferred-job-dispatcher");
        this.dispatcher.setDaemon(true);
    }

    @PostConstruct
    void start() {
        dispatcher.start();
        log.info("Throttling demo started with concurrency={} queue={} softLimit={}%",
                gate.capacity(), systemLimits.get().maxQueue(), systemLimits.get().softLimitPercent());
    }

    @PreDestroy
    void stop() {
        running = false;
        dispatcher.interrupt();
        workers.shutdownNow();
    }

    public CompletableFuture<ThrottleResult> generate(
            String tenant, Priority priority, ThrottleMode mode, int units) {

        long startNanos = System.nanoTime();

        if (units < MIN_UNITS || units > MAX_UNITS) {
            logEvent(tenant, priority, mode, ThrottleOutcome.BAD_REQUEST, 400, 0,
                    "invalid cost " + units);
            return CompletableFuture.completedFuture(reject(400, tenant, priority, mode,
                    "invalid-cost", "Cost must be between " + MIN_UNITS + " and " + MAX_UNITS + " units",
                    0, "request", Map.of()));
        }
        if (!rateLimiter.isKnown(tenant)) {
            logEvent(tenant, priority, mode, ThrottleOutcome.BAD_REQUEST, 400, 0,
                    "unknown tenant");
            return CompletableFuture.completedFuture(reject(400, tenant, priority, mode,
                    "unknown-tenant", "Unknown tenant '" + tenant + "'",
                    0, "tenant", Map.of()));
        }

        TokenBucketRateLimiter.RateLimitResult rate = rateLimiter.tryConsume(tenant, units);
        if (!rate.allowed()) {
            metrics.rejected(tenant, ThrottleOutcome.RATE_LIMITED);
            logEvent(tenant, priority, mode, ThrottleOutcome.RATE_LIMITED, 429, 0,
                    "tenant quota exhausted; retry in " + rate.retryAfterSeconds() + "s");
            return CompletableFuture.completedFuture(reject(429, tenant, priority, mode,
                    "tenant-rate-limit",
                    "Tenant quota exceeded for " + tenant + " (cost " + units + " units)",
                    rate.retryAfterSeconds(), "tenant", rateHeaders(rate)));
        }

        SystemLimits limits = systemLimits.get();

        if ((mode == ThrottleMode.REJECT || mode == ThrottleMode.BLOCK)
                && priority == Priority.LOW
                && gate.utilizationPercent() >= limits.softLimitPercent()) {
            metrics.rejected(tenant, ThrottleOutcome.LOAD_SHED);
            logEvent(tenant, priority, mode, ThrottleOutcome.LOAD_SHED, 503, 0,
                    "low priority shed above " + limits.softLimitPercent() + "% utilization");
            return CompletableFuture.completedFuture(reject(503, tenant, priority, mode,
                    "priority-load-shed",
                    "System is above its soft limit; low-priority work is shed first",
                    2, "priority", rateHeaders(rate)));
        }

        return switch (mode) {
            case REJECT -> {
                if (!gate.tryAcquire()) {
                    metrics.rejected(tenant, ThrottleOutcome.CAPACITY_REJECTED);
                    logEvent(tenant, priority, mode, ThrottleOutcome.CAPACITY_REJECTED, 503, 0,
                            "no concurrency slot available");
                    yield CompletableFuture.completedFuture(reject(503, tenant, priority, mode,
                            "system-capacity", "No concurrency slot available", 1,
                            "system", rateHeaders(rate)));
                }
                yield executeSync(tenant, priority, mode, units, false, rate, startNanos);
            }
            case BLOCK -> {
                boolean acquired = acquireWithTimeout(limits.maxWaitMs());
                if (!acquired) {
                    metrics.rejected(tenant, ThrottleOutcome.TIMEOUT);
                    logEvent(tenant, priority, mode, ThrottleOutcome.TIMEOUT, 503,
                            elapsedMillis(startNanos), "block wait timed out");
                    yield CompletableFuture.completedFuture(reject(503, tenant, priority, mode,
                            "block-timeout",
                            "Timed out after " + limits.maxWaitMs() + "ms waiting for capacity",
                            1, "system", rateHeaders(rate)));
                }
                yield executeSync(tenant, priority, mode, units, false, rate, startNanos);
            }
            case DEGRADE -> {
                boolean degraded = gate.utilizationPercent() >= limits.softLimitPercent()
                        || queueUtilizationPercent(limits) >= limits.softLimitPercent();
                boolean acquired = acquireWithTimeout(limits.maxWaitMs());
                if (!acquired) {
                    metrics.rejected(tenant, ThrottleOutcome.TIMEOUT);
                    logEvent(tenant, priority, mode, ThrottleOutcome.TIMEOUT, 503,
                            elapsedMillis(startNanos), "degraded request timed out waiting for capacity");
                    yield CompletableFuture.completedFuture(reject(503, tenant, priority, mode,
                            "block-timeout",
                            "Timed out after " + limits.maxWaitMs() + "ms waiting for capacity",
                            1, "system", rateHeaders(rate)));
                }
                yield executeSync(tenant, priority, mode, units, degraded, rate, startNanos);
            }
            case DEFER -> defer(tenant, priority, units, rate, startNanos);
        };
    }

    private CompletableFuture<ThrottleResult> executeSync(
            String tenant,
            Priority priority,
            ThrottleMode mode,
            int units,
            boolean degraded,
            TokenBucketRateLimiter.RateLimitResult rate,
            long startNanos) {

        String requestId = UUID.randomUUID().toString();
        SystemLimits limits = systemLimits.get();
        metrics.accepted(tenant);
        if (degraded) {
            metrics.degraded(tenant);
        }

        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    ReportResponse report = reportGenerator.generate(
                            requestId, tenant, priority, mode, units, degraded,
                            limits.baseWorkMs(), limits.degradedWorkMs());
                    long durationMs = elapsedMillis(startNanos);
                    metrics.completed(tenant, durationMs);
                    logEvent(tenant, priority, mode,
                            degraded ? ThrottleOutcome.DEGRADED : ThrottleOutcome.COMPLETED,
                            200, durationMs, degraded
                                    ? "served degraded summary"
                                    : "served full report");
                    return new ThrottleResult(200, report,
                            responseHeaders(requestId, tenant, mode, rate, degraded));
                } catch (RuntimeException e) {
                    long durationMs = elapsedMillis(startNanos);
                    metrics.failed(tenant);
                    logEvent(tenant, priority, mode, ThrottleOutcome.FAILED, 500, durationMs,
                            e.getMessage());
                    return new ThrottleResult(500,
                            new ThrottleError(Instant.now(), 500, "internal-error",
                                    e.getMessage(), null, "system"),
                            Map.of("X-Request-Id", requestId));
                } finally {
                    gate.release();
                }
            }, workers);
        } catch (RejectedExecutionException e) {
            gate.release();
            metrics.failed(tenant);
            return CompletableFuture.completedFuture(new ThrottleResult(500,
                    new ThrottleError(Instant.now(), 500, "executor-unavailable",
                            "Worker executor is shutting down", null, "system"),
                    Map.of()));
        }
    }

    private CompletableFuture<ThrottleResult> defer(
            String tenant,
            Priority priority,
            int units,
            TokenBucketRateLimiter.RateLimitResult rate,
            long startNanos) {

        SystemLimits limits = systemLimits.get();
        DeferredJob job;
        int queuePosition;

        synchronized (deferQueue) {
            if (deferQueue.size() >= limits.maxQueue()) {
                metrics.rejected(tenant, ThrottleOutcome.QUEUE_REJECTED);
                logEvent(tenant, priority, ThrottleMode.DEFER, ThrottleOutcome.QUEUE_REJECTED,
                        503, elapsedMillis(startNanos), "deferred queue is full");
                return CompletableFuture.completedFuture(reject(503, tenant, priority,
                        ThrottleMode.DEFER, "queue-full",
                        "Deferred queue is full (" + limits.maxQueue() + " jobs)",
                        2, "queue", rateHeaders(rate)));
            }
            job = jobStore.create(tenant, priority, units);
            deferQueue.offer(job);
            queuePosition = deferQueue.size();
        }

        metrics.accepted(tenant);
        metrics.deferred(tenant);
        logEvent(tenant, priority, ThrottleMode.DEFER, ThrottleOutcome.DEFERRED, 202, 0,
                "queued at position " + queuePosition);

        Map<String, String> headers = responseHeaders(job.id(), tenant, ThrottleMode.DEFER, rate, false);
        headers.put("Location", "/api/jobs/" + job.id());
        return CompletableFuture.completedFuture(new ThrottleResult(202,
                new JobAccepted(job.id(), "QUEUED", queuePosition, "/api/jobs/" + job.id()),
                headers));
    }

    private void dispatchLoop() {
        while (running) {
            DeferredJob job;
            try {
                job = deferQueue.take();
            } catch (InterruptedException e) {
                if (!running) {
                    Thread.currentThread().interrupt();
                    return;
                }
                continue;
            }

            try {
                gate.acquire();
            } catch (InterruptedException e) {
                if (!running) {
                    Thread.currentThread().interrupt();
                    return;
                }
                synchronized (deferQueue) {
                    deferQueue.offer(job);
                }
                continue;
            }

            job.markRunning();
            try {
                workers.submit(() -> executeDeferred(job));
            } catch (RejectedExecutionException e) {
                gate.release();
                job.fail("Worker executor is shutting down");
                metrics.failed(job.tenant());
            }
        }
    }

    private void executeDeferred(DeferredJob job) {
        long startNanos = System.nanoTime();
        try {
            SystemLimits limits = systemLimits.get();
            ReportResponse report = reportGenerator.generate(
                    job.id(), job.tenant(), job.priority(), ThrottleMode.DEFER,
                    job.units(), false, limits.baseWorkMs(), limits.degradedWorkMs());
            long durationMs = elapsedMillis(startNanos);
            job.complete(report);
            metrics.completed(job.tenant(), durationMs);
            logEvent(job.tenant(), job.priority(), ThrottleMode.DEFER,
                    ThrottleOutcome.COMPLETED, 200, durationMs, "deferred job completed");
        } catch (RuntimeException e) {
            long durationMs = elapsedMillis(startNanos);
            job.fail(e.getMessage());
            metrics.failed(job.tenant());
            logEvent(job.tenant(), job.priority(), ThrottleMode.DEFER,
                    ThrottleOutcome.FAILED, 500, durationMs, e.getMessage());
        } finally {
            gate.release();
        }
    }

    private boolean acquireWithTimeout(long timeoutMs) {
        try {
            return gate.tryAcquire(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private ThrottleResult reject(
            int status,
            String tenant,
            Priority priority,
            ThrottleMode mode,
            String reason,
            String message,
            long retryAfterSeconds,
            String scope,
            Map<String, String> baseHeaders) {

        Map<String, String> headers = new LinkedHashMap<>(baseHeaders);
        headers.put("X-Tenant-Id", tenant);
        headers.put("X-Throttle-Mode", mode.name());
        headers.put("X-Throttle-Reason", reason);
        if (retryAfterSeconds > 0) {
            headers.put("Retry-After", String.valueOf(retryAfterSeconds));
        }
        ThrottleError error = new ThrottleError(
                Instant.now(), status, reason, message,
                retryAfterSeconds > 0 ? retryAfterSeconds : null, scope);
        return new ThrottleResult(status, error, headers);
    }

    private Map<String, String> responseHeaders(
            String requestId,
            String tenant,
            ThrottleMode mode,
            TokenBucketRateLimiter.RateLimitResult rate,
            boolean degraded) {

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Request-Id", requestId);
        headers.put("X-Tenant-Id", tenant);
        headers.put("X-Throttle-Mode", mode.name());
        headers.put("X-RateLimit-Limit", String.valueOf(rate.limit()));
        headers.put("X-RateLimit-Remaining", String.valueOf(rate.remaining()));
        headers.put("X-Degraded", String.valueOf(degraded));
        return headers;
    }

    private Map<String, String> rateHeaders(TokenBucketRateLimiter.RateLimitResult rate) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-RateLimit-Limit", String.valueOf(rate.limit()));
        headers.put("X-RateLimit-Remaining", String.valueOf(rate.remaining()));
        return headers;
    }

    private double queueUtilizationPercent(SystemLimits limits) {
        if (limits.maxQueue() <= 0) {
            return deferQueue.isEmpty() ? 0 : 100;
        }
        return Math.min(100.0, deferQueue.size() * 100.0 / limits.maxQueue());
    }

    private void logEvent(
            String tenant,
            Priority priority,
            ThrottleMode mode,
            ThrottleOutcome outcome,
            int status,
            long durationMs,
            String detail) {

        eventLog.add(new ThrottleEvent(
                Instant.now(), tenant, priority, mode, outcome, status, durationMs, detail));
    }

    private long elapsedMillis(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    public JobView getJob(String jobId) {
        return jobStore.find(jobId).map(DeferredJob::view).orElse(null);
    }

    public List<JobView> recentJobs(int limit) {
        return jobStore.recent(limit);
    }

    public List<ThrottleEvent> recentEvents(int limit) {
        return eventLog.recent(limit);
    }

    public MetricsSnapshot metricsSnapshot() {
        SystemLimits limits = systemLimits.get();
        return metrics.snapshot(gate.inUse(), gate.capacity(), deferQueue.size(), limits.maxQueue());
    }

    public AdminConfig config() {
        return new AdminConfig(systemLimits.get(), rateLimiter.limits());
    }

    public AdminConfig updateSystemLimits(SystemLimits request) {
        validateSystemLimits(request);
        SystemLimits previous = systemLimits.getAndSet(request);
        gate.setCapacity(request.maxConcurrent());
        logEvent("system", Priority.NORMAL, ThrottleMode.REJECT, ThrottleOutcome.CONFIG_UPDATED,
                200, 0, "system limits updated: concurrency "
                        + previous.maxConcurrent() + " -> " + request.maxConcurrent()
                        + ", queue " + previous.maxQueue() + " -> " + request.maxQueue());
        return config();
    }

    public AdminConfig updateTenantLimit(String tenantId, TenantLimitRequest request) {
        if (!rateLimiter.isKnown(tenantId)) {
            throw new IllegalArgumentException("Unknown tenant: " + tenantId);
        }
        validateTenantLimit(request.capacity(), request.refillPerSecond());
        rateLimiter.configure(tenantId, request.capacity(), request.refillPerSecond());
        logEvent(tenantId, Priority.NORMAL, ThrottleMode.REJECT, ThrottleOutcome.CONFIG_UPDATED,
                200, 0, "tenant quota updated to capacity=" + request.capacity()
                        + ", refill=" + request.refillPerSecond() + "/s");
        return config();
    }

    private static void validateSystemLimits(SystemLimits limits) {
        if (limits.maxConcurrent() < 1 || limits.maxConcurrent() > 16) {
            throw new IllegalArgumentException("maxConcurrent must be between 1 and 16");
        }
        if (limits.maxQueue() < 0 || limits.maxQueue() > 100) {
            throw new IllegalArgumentException("maxQueue must be between 0 and 100");
        }
        if (limits.softLimitPercent() < 1 || limits.softLimitPercent() > 100) {
            throw new IllegalArgumentException("softLimitPercent must be between 1 and 100");
        }
        if (limits.maxWaitMs() < 0 || limits.maxWaitMs() > 10_000) {
            throw new IllegalArgumentException("maxWaitMs must be between 0 and 10000");
        }
        if (limits.baseWorkMs() < 50 || limits.baseWorkMs() > 5_000) {
            throw new IllegalArgumentException("baseWorkMs must be between 50 and 5000");
        }
        if (limits.degradedWorkMs() < 10 || limits.degradedWorkMs() > 2_000) {
            throw new IllegalArgumentException("degradedWorkMs must be between 10 and 2000");
        }
    }

    private static void validateTenantLimit(int capacity, double refillPerSecond) {
        if (capacity < 1 || capacity > 100) {
            throw new IllegalArgumentException("tenant capacity must be between 1 and 100");
        }
        if (refillPerSecond < 0.1 || refillPerSecond > 100) {
            throw new IllegalArgumentException("tenant refillPerSecond must be between 0.1 and 100");
        }
    }
}
