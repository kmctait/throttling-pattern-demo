package com.example.throttlingdemo.core;

public enum ThrottleOutcome {
    ACCEPTED,
    DEGRADED,
    DEFERRED,
    COMPLETED,
    FAILED,
    RATE_LIMITED,
    CAPACITY_REJECTED,
    QUEUE_REJECTED,
    LOAD_SHED,
    TIMEOUT,
    BAD_REQUEST,
    CONFIG_UPDATED
}
