package com.engineeringwithspringboot.scalingwrites.live;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The wire format between the layers: {@code "7:12,9:3"} means comment 7 +12, comment 9 +3
 * (or, in a snapshot, comment 7 is at 12). Small and readable in a console consumer.
 */
final class Deltas {

    static String encode(Map<Long, Long> counts) {
        return counts.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(","));
    }

    static Map<Long, Long> decode(String value) {
        var counts = new LinkedHashMap<Long, Long>();
        for (var pair : value.split(",")) {
            int colon = pair.indexOf(':');
            counts.merge(Long.parseLong(pair.substring(0, colon)), Long.parseLong(pair.substring(colon + 1)), Long::sum);
        }
        return counts;
    }

    private Deltas() {
    }
}
