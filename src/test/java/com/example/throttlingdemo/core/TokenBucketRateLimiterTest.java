package com.example.throttlingdemo.core;

import com.example.throttlingdemo.model.TenantLimit;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class TokenBucketRateLimiterTest {

    @Test
    void allowsBurstThenRejectsWithRetryAfter() {
        AtomicLong clock = new AtomicLong(0);
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                Map.of("tenant-a", new TenantLimit("tenant-a", 3, 1)), clock::get);

        assertThat(limiter.tryConsume("tenant-a", 1).allowed()).isTrue();
        assertThat(limiter.tryConsume("tenant-a", 1).allowed()).isTrue();
        assertThat(limiter.tryConsume("tenant-a", 1).allowed()).isTrue();

        TokenBucketRateLimiter.RateLimitResult rejected = limiter.tryConsume("tenant-a", 1);
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.remaining()).isZero();
        assertThat(rejected.retryAfterSeconds()).isEqualTo(1);
    }

    @Test
    void weightsRequestsByCost() {
        AtomicLong clock = new AtomicLong(0);
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                Map.of("tenant-a", new TenantLimit("tenant-a", 5, 1)), clock::get);

        TokenBucketRateLimiter.RateLimitResult first = limiter.tryConsume("tenant-a", 3);
        assertThat(first.allowed()).isTrue();
        assertThat(first.remaining()).isEqualTo(2);

        TokenBucketRateLimiter.RateLimitResult second = limiter.tryConsume("tenant-a", 3);
        assertThat(second.allowed()).isFalse();
        assertThat(second.retryAfterSeconds()).isEqualTo(1);
    }

    @Test
    void refillsTokensOverTime() {
        AtomicLong clock = new AtomicLong(0);
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                Map.of("tenant-a", new TenantLimit("tenant-a", 2, 2)), clock::get);

        assertThat(limiter.tryConsume("tenant-a", 2).allowed()).isTrue();
        assertThat(limiter.tryConsume("tenant-a", 1).allowed()).isFalse();

        clock.addAndGet(1_000_000_000L);

        assertThat(limiter.tryConsume("tenant-a", 2).allowed()).isTrue();
    }

    @Test
    void keepsIndependentBucketsPerTenant() {
        AtomicLong clock = new AtomicLong(0);
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(Map.of(
                "tenant-a", new TenantLimit("tenant-a", 1, 1),
                "tenant-b", new TenantLimit("tenant-b", 2, 1)), clock::get);

        assertThat(limiter.tryConsume("tenant-a", 1).allowed()).isTrue();
        assertThat(limiter.tryConsume("tenant-a", 1).allowed()).isFalse();
        assertThat(limiter.tryConsume("tenant-b", 2).allowed()).isTrue();
    }
}
