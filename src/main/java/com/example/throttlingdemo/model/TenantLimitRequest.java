package com.example.throttlingdemo.model;

public record TenantLimitRequest(int capacity, double refillPerSecond) {
}
