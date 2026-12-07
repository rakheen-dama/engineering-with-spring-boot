package com.engineeringwithspringboot.scalingwrites.live;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** A simulated viewer: the like counts their screen shows. Totals only move forward. */
public class Viewer {

    private final long id;
    private final Map<Long, Long> likes = new ConcurrentHashMap<>();

    Viewer(long id) {
        this.id = id;
    }

    public long id() {
        return id;
    }

    public long likesOn(long commentId) {
        return likes.getOrDefault(commentId, 0L);
    }

    void show(Map<Long, Long> totals) {
        totals.forEach((comment, total) -> likes.merge(comment, total, Math::max));
    }
}
