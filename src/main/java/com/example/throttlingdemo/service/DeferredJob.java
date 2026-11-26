package com.example.throttlingdemo.service;

import com.example.throttlingdemo.core.Priority;
import com.example.throttlingdemo.core.ThrottleMode;
import com.example.throttlingdemo.model.JobState;
import com.example.throttlingdemo.model.JobView;
import com.example.throttlingdemo.model.ReportResponse;

import java.time.Instant;

/**
 * A unit of deferred work. Natural ordering puts higher priorities first and
 * preserves FIFO order within the same priority.
 */
public final class DeferredJob implements Comparable<DeferredJob> {

    private final String id;
    private final String tenant;
    private final Priority priority;
    private final int units;
    private final long sequence;
    private final Instant submittedAt;

    private volatile JobState state = JobState.QUEUED;
    private volatile Instant startedAt;
    private volatile Instant completedAt;
    private volatile ReportResponse result;
    private volatile String error;

    public DeferredJob(String id, String tenant, Priority priority, int units, long sequence) {
        this.id = id;
        this.tenant = tenant;
        this.priority = priority;
        this.units = units;
        this.sequence = sequence;
        this.submittedAt = Instant.now();
    }

    @Override
    public int compareTo(DeferredJob other) {
        int byPriority = Integer.compare(other.priority.ordinal(), this.priority.ordinal());
        if (byPriority != 0) {
            return byPriority;
        }
        return Long.compare(this.sequence, other.sequence);
    }

    public synchronized void markRunning() {
        if (state == JobState.QUEUED) {
            state = JobState.RUNNING;
            startedAt = Instant.now();
        }
    }

    public synchronized void complete(ReportResponse result) {
        this.result = result;
        this.state = JobState.COMPLETED;
        this.completedAt = Instant.now();
    }

    public synchronized void fail(String error) {
        this.error = error;
        this.state = JobState.FAILED;
        this.completedAt = Instant.now();
    }

    public boolean isTerminal() {
        return state == JobState.COMPLETED || state == JobState.FAILED;
    }

    public JobView view() {
        return new JobView(
                id,
                tenant,
                priority,
                ThrottleMode.DEFER,
                units,
                state,
                submittedAt,
                startedAt,
                completedAt,
                result,
                error);
    }

    public String id() {
        return id;
    }

    public String tenant() {
        return tenant;
    }

    public Priority priority() {
        return priority;
    }

    public int units() {
        return units;
    }

    public Instant submittedAt() {
        return submittedAt;
    }

    public Instant completedAt() {
        return completedAt;
    }
}
