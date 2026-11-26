package com.example.throttlingdemo.service;

import com.example.throttlingdemo.core.Priority;
import com.example.throttlingdemo.core.ThrottleMode;
import com.example.throttlingdemo.model.ReportResponse;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Simulates an expensive report render. A request's cost is normalised with
 * {@code units}: larger reports take longer and consume more quota.
 */
@Component
public class ReportGenerator {

    private static final List<String> FULL_SECTIONS =
            List.of("summary", "orders", "inventory", "forecast", "appendix");
    private static final List<String> DEGRADED_SECTIONS = List.of("summary");

    public ReportResponse generate(
            String requestId,
            String tenant,
            Priority priority,
            ThrottleMode mode,
            int units,
            boolean degraded,
            long baseWorkMs,
            long degradedWorkMs) {

        long workMs = degraded ? degradedWorkMs : baseWorkMs * units;
        sleep(workMs);
        return new ReportResponse(
                requestId,
                tenant,
                priority,
                mode,
                degraded,
                units,
                degraded ? DEGRADED_SECTIONS : FULL_SECTIONS,
                workMs,
                Instant.now());
    }

    private void sleep(long workMs) {
        try {
            Thread.sleep(workMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Report generation was interrupted", e);
        }
    }
}
