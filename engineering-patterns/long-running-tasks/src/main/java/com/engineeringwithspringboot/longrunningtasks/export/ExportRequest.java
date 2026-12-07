package com.engineeringwithspringboot.longrunningtasks.export;

/**
 * "Export my account": {@code pages} is how big the export is, which is all a submitter can
 * know about how long it will take.
 *
 * @param pageMillis demo knob: overrides the configured cost per page, so a test can submit a
 *                   job that lies about its size (episode 7). {@code null} = the configured cost.
 */
public record ExportRequest(long accountId, int pages, Integer pageMillis) {

    /** Caps, so one request cannot occupy a worker for days. The worst case is ~28 hours. */
    public static final int MAX_PAGES = 10_000;
    public static final int MAX_PAGE_MILLIS = 10_000;

    public ExportRequest {
        if (pages < 1 || pages > MAX_PAGES) {
            throw new IllegalArgumentException("pages must be between 1 and " + MAX_PAGES);
        }
        if (pageMillis != null && (pageMillis < 0 || pageMillis > MAX_PAGE_MILLIS)) {
            throw new IllegalArgumentException("pageMillis must be between 0 and " + MAX_PAGE_MILLIS);
        }
    }

    public static ExportRequest of(long accountId, int pages) {
        return new ExportRequest(accountId, pages, null);
    }
}
