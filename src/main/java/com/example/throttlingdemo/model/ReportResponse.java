package com.example.throttlingdemo.model;

import com.example.throttlingdemo.core.Priority;
import com.example.throttlingdemo.core.ThrottleMode;

import java.time.Instant;
import java.util.List;

public record ReportResponse(
        String requestId,
        String tenant,
        Priority priority,
        ThrottleMode mode,
        boolean degraded,
        int units,
        List<String> sections,
        long simulatedWorkMs,
        Instant generatedAt) {
}
