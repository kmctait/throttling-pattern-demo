package com.example.throttlingdemo.core;

/** The throttling strategies compared by the demo. */
public enum ThrottleMode {
    /** Reject immediately when no capacity is available. */
    REJECT,
    /** Wait for capacity, up to a bounded timeout. */
    BLOCK,
    /** Queue the work and return a job id for later polling. */
    DEFER,
    /** Serve a cheaper summary when the system is above its soft limit. */
    DEGRADE
}
