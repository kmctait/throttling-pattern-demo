package com.example.throttlingdemo.model;

import com.example.throttlingdemo.core.Priority;
import com.example.throttlingdemo.core.ThrottleMode;
import com.example.throttlingdemo.core.ThrottleOutcome;

import java.time.Instant;

public record ThrottleEvent(
        Instant at,
        String tenant,
        Priority priority,
        ThrottleMode mode,
        ThrottleOutcome outcome,
        int status,
        long durationMs,
        String detail) {
}
