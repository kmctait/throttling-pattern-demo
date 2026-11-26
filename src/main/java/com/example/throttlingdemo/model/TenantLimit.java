package com.example.throttlingdemo.model;

public record TenantLimit(String tenantId, int capacity, double refillPerSecond) {
}
