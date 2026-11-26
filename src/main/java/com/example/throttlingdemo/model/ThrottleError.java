package com.example.throttlingdemo.model;

import java.time.Instant;

public record ThrottleError(
        Instant timestamp,
        int status,
        String reason,
        String message,
        Long retryAfterSeconds,
        String scope) {
}
