package com.engineeringwithspringboot.apidesign.pagination;

/**
 * What the client asked for. {@code venueId} is an optional filter (a query parameter, not a path segment);
 * {@code offset} and {@code cursor} are each understood by one strategy only.
 */
public record PageRequest(Long venueId, Integer limit, Integer offset, String cursor) {

    public static final int DEFAULT_LIMIT = 20;
    /** No client gets more than this per page, whatever it asks for. */
    public static final int MAX_LIMIT = 100;

    /** The page size actually used: the default when absent, never above {@link #MAX_LIMIT}. */
    public int cappedLimit() {
        return limit == null || limit < 1 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
    }
}
