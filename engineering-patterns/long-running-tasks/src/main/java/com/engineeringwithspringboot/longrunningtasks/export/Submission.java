package com.engineeringwithspringboot.longrunningtasks.export;

import java.time.Duration;

/** What the caller hears back when it asks for an export. */
public sealed interface Submission {

    long NO_JOB = -1;

    /** Episode 1 only: the work was done inside the request. */
    record Completed(long jobId, String result) implements Submission {}

    /** The job is saved and will run; poll {@code GET /jobs/{jobId}}. */
    record Accepted(long jobId) implements Submission {}

    /** Episode 6: too much work is already waiting. Try again later. No job was created. */
    record Rejected(Duration retryAfter) implements Submission {}

    default long jobId() {
        return switch (this) {
            case Completed c -> c.jobId();
            case Accepted a -> a.jobId();
            case Rejected r -> NO_JOB;
        };
    }
}
