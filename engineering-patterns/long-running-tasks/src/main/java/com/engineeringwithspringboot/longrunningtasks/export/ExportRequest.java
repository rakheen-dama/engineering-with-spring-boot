package com.engineeringwithspringboot.longrunningtasks.export;

/**
 * "Export my account": {@code pages} is how big the export is, which is all a submitter can
 * know about how long it will take.
 *
 * @param pageMillis demo knob: overrides the configured cost per page, so a test can submit a
 *                   job that lies about its size (episode 7). {@code null} = the configured cost.
 */
public record ExportRequest(long accountId, int pages, Integer pageMillis) {

    public ExportRequest {
        if (pages < 1) {
            throw new IllegalArgumentException("pages must be at least 1");
        }
        if (pageMillis != null && pageMillis < 0) {
            throw new IllegalArgumentException("pageMillis must not be negative");
        }
    }

    public static ExportRequest of(long accountId, int pages) {
        return new ExportRequest(accountId, pages, null);
    }
}
