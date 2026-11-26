package com.example.throttlingdemo.service;

import com.example.throttlingdemo.core.Priority;
import com.example.throttlingdemo.model.JobView;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class JobStore {

    private static final int MAX_JOBS = 2_000;
    private static final Duration RETENTION = Duration.ofMinutes(10);

    private final Map<String, DeferredJob> jobs = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    public DeferredJob create(String tenant, Priority priority, int units) {
        cleanupIfNeeded();
        DeferredJob job = new DeferredJob(
                UUID.randomUUID().toString(), tenant, priority, units, sequence.incrementAndGet());
        jobs.put(job.id(), job);
        return job;
    }

    public Optional<DeferredJob> find(String jobId) {
        return Optional.ofNullable(jobs.get(jobId));
    }

    public List<JobView> recent(int limit) {
        int capped = Math.max(1, Math.min(limit, 100));
        return jobs.values().stream()
                .sorted(Comparator.comparing(DeferredJob::submittedAt).reversed())
                .limit(capped)
                .map(DeferredJob::view)
                .toList();
    }

    private void cleanupIfNeeded() {
        if (jobs.size() < MAX_JOBS) {
            return;
        }
        Instant cutoff = Instant.now().minus(RETENTION);
        jobs.entrySet().removeIf(entry ->
                entry.getValue().isTerminal()
                        && entry.getValue().completedAt() != null
                        && entry.getValue().completedAt().isBefore(cutoff));
    }
}
