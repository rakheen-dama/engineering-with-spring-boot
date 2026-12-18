package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** How often a clip that had a run already was announced again: worth a line on the page, not worth keeping. */
@Component
class Repeats {

    private static final int MOST = 1000;

    private final Map<UUID, Integer> counts = new LinkedHashMap<>() {

        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Integer> eldest) {
            return size() > MOST;
        }
    };

    synchronized void heard(UUID clipId) {
        counts.merge(clipId, 1, Integer::sum);
    }

    synchronized int of(UUID clipId) {
        return counts.getOrDefault(clipId, 0);
    }
}
