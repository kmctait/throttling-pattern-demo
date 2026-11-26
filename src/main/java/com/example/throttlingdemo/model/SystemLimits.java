package com.example.throttlingdemo.model;

public record SystemLimits(
        int maxConcurrent,
        int maxQueue,
        int softLimitPercent,
        long maxWaitMs,
        long baseWorkMs,
        long degradedWorkMs) {
}
