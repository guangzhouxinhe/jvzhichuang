package com.antshorttv.execution;

import java.time.Duration;

/** Resource contention is rescheduled without provider failure or settlement. */
public class AiExecutionDeferredException extends RuntimeException {
    private final Duration delay;

    public AiExecutionDeferredException(String message) { this(message, Duration.ofSeconds(10)); }

    public AiExecutionDeferredException(String message, Duration delay) {
        super(message);
        this.delay = delay;
    }

    public Duration delay() { return delay; }
}
