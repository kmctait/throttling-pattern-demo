package com.example.throttlingdemo.model;

import com.example.throttlingdemo.core.Priority;
import com.example.throttlingdemo.core.ThrottleMode;

import java.time.Instant;

public record JobView(
        String jobId,
        String tenant,
        Priority priority,
        ThrottleMode mode,
        int units,
        JobState state,
        Instant submittedAt,
        Instant startedAt,
        Instant completedAt,
        ReportResponse result,
        String error) {
}
