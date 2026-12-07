package com.engineeringwithspringboot.longrunningtasks.export;

/** A job as a worker sees it after claiming it. */
public record Job(long id, String strategy, long accountId, int pages, int pageMillis, String queue,
                  Status status, int attempts) {

    public enum Status { PENDING, PROCESSING, COMPLETED, DEAD }
}
