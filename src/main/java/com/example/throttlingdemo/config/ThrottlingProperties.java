package com.example.throttlingdemo.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

@ConfigurationProperties(prefix = "throttling")
public record ThrottlingProperties(
        int maxConcurrent,
        int maxQueue,
        int softLimitPercent,
        long maxWaitMs,
        long baseWorkMs,
        long degradedWorkMs,
        Map<String, Tenant> tenants) {

    public record Tenant(int capacity, double refillPerSecond) {
    }
}
