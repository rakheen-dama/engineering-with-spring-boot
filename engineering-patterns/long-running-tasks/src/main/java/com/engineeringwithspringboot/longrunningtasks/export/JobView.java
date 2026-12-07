package com.engineeringwithspringboot.longrunningtasks.export;

import java.time.OffsetDateTime;

/** A job as {@code GET /jobs/{id}} shows it. */
public record JobView(long id, String strategy, long accountId, int pages, String queue, Job.Status status,
                      int attempts, OffsetDateTime createdAt, OffsetDateTime startedAt,
                      OffsetDateTime completedAt, String result) {
}
