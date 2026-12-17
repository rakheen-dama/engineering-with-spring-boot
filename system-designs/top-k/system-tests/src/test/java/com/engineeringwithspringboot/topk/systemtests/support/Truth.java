package com.engineeringwithspringboot.topk.systemtests.support;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Every view the test sent in one system, and the exact top K the system should answer, computed independently. */
public final class Truth {

    private final List<View> views = new ArrayList<>();

    public synchronized void add(List<View> sent) {
        views.addAll(sent);
    }

    public synchronized long total() {
        return views.size();
    }

    /** Each video's views in the window at {@code now}. */
    public synchronized Map<String, Long> counts(String window, Instant now) {
        var bounds = Windows.of(window, now);
        var counts = new HashMap<String, Long>();
        for (var v : views) {
            if (bounds.contains(v.viewedAt())) {
                counts.merge(v.videoId(), 1L, Long::sum);
            }
        }
        return counts;
    }

    public List<Ranked> top(String window, Instant now, int k) {
        return counts(window, now).entrySet().stream().map(e -> new Ranked(e.getKey(), e.getValue()))
                .sorted(Ranked.ORDER).limit(k).toList();
    }
}
