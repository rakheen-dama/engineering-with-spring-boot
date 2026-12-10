package com.engineeringwithspringboot.datamodeling.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Request sizes: a page holds 1 to 100 rows; a demo seed makes at most 10,000 rows. */
public final class Params {

    public static final int MAX_PAGE = 100;
    public static final int MAX_SEED = 10_000;

    private Params() {
    }

    public static int page(int limit) {
        return Math.clamp(limit, 1, MAX_PAGE);
    }

    public static int positive(String name, int value) {
        if (value < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, name + " must be at least 1, was " + value);
        return value;
    }

    public static int seed(String name, int count) {
        if (count < 0 || count > MAX_SEED) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, name + " must be 0 to " + MAX_SEED + ", was " + count);
        }
        return count;
    }
}
