package com.example.throttlingdemo.core;

import com.example.throttlingdemo.model.TenantLimit;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Per-tenant token bucket. Each request consumes a weighted cost so cheap and
 * expensive operations can be normalised against the same quota.
 */
public final class TokenBucketRateLimiter {

    private final Map<String, TenantLimit> limits = new ConcurrentHashMap<>();
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final LongSupplier nanoClock;

    public TokenBucketRateLimiter(Map<String, TenantLimit> initialLimits) {
        this(initialLimits, System::nanoTime);
    }

    TokenBucketRateLimiter(Map<String, TenantLimit> initialLimits, LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
        initialLimits.forEach((tenantId, limit) ->
                configure(tenantId, limit.capacity(), limit.refillPerSecond()));
    }

    public void configure(String tenantId, int capacity, double refillPerSecond) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1");
        }
        if (refillPerSecond <= 0) {
            throw new IllegalArgumentException("refillPerSecond must be positive");
        }
        TenantLimit limit = new TenantLimit(tenantId, capacity, refillPerSecond);
        limits.put(tenantId, limit);
        buckets.put(tenantId, new Bucket(capacity, refillPerSecond, nanoClock.getAsLong()));
    }

    public boolean isKnown(String tenantId) {
        return limits.containsKey(tenantId);
    }

    public TenantLimit limit(String tenantId) {
        return limits.get(tenantId);
    }

    public Map<String, TenantLimit> limits() {
        return Map.copyOf(limits);
    }

    public RateLimitResult tryConsume(String tenantId, int units) {
        TenantLimit limit = limits.get(tenantId);
        if (limit == null) {
            throw new IllegalArgumentException("Unknown tenant: " + tenantId);
        }
        if (units < 1) {
            throw new IllegalArgumentException("units must be at least 1");
        }
        Bucket bucket = buckets.computeIfAbsent(tenantId,
                key -> new Bucket(limit.capacity(), limit.refillPerSecond(), nanoClock.getAsLong()));
        return bucket.tryConsume(units, nanoClock.getAsLong());
    }

    public record RateLimitResult(
            boolean allowed,
            int limit,
            int remaining,
            long retryAfterSeconds) {
    }

    private static final class Bucket {

        private final int capacity;
        private final double refillPerSecond;
        private double tokens;
        private long lastRefillNanos;

        private Bucket(int capacity, double refillPerSecond, long nowNanos) {
            this.capacity = capacity;
            this.refillPerSecond = refillPerSecond;
            this.tokens = capacity;
            this.lastRefillNanos = nowNanos;
        }

        private synchronized RateLimitResult tryConsume(int units, long nowNanos) {
            refill(nowNanos);
            if (tokens >= units) {
                tokens -= units;
                return new RateLimitResult(true, capacity, (int) Math.floor(tokens), 0);
            }
            double missing = units - tokens;
            long retryAfter = Math.max(1, (long) Math.ceil(missing / refillPerSecond));
            return new RateLimitResult(false, capacity, (int) Math.floor(tokens), retryAfter);
        }

        private void refill(long nowNanos) {
            long elapsedNanos = nowNanos - lastRefillNanos;
            if (elapsedNanos <= 0) {
                return;
            }
            double elapsedSeconds = elapsedNanos / 1_000_000_000.0d;
            tokens = Math.min(capacity, tokens + elapsedSeconds * refillPerSecond);
            lastRefillNanos = nowNanos;
        }
    }
}
