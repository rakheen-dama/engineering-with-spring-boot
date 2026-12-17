package com.engineeringwithspringboot.topk.counter.consume;

/**
 * Episode 11: which request a view came in, and which attempt of it. A player resends a request with the same key;
 * each attempt has its own copy id. Both null for a view sent without a key: it always counts.
 */
public record Copy(String requestKey, String copyId) {

    public static final Copy NONE = new Copy(null, null);
}
