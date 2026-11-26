package com.example.throttlingdemo.model;

public record TenantMetrics(
        String tenant,
        long accepted,
        long rejected,
        long completed,
        long degraded,
        long deferred) {
}
