package com.engineeringwithspringboot.timescaledb.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Query;
import com.engineeringwithspringboot.timescaledb.rollup.Point;
import java.util.LinkedHashMap;
import java.util.Map;

/** A chart query's points, keyed like {@link Truth}, and the check that they are the fleet's. */
public final class Answers {

    public static Map<String, Double> chart(Explain explain, Query query) {
        var answer = new LinkedHashMap<String, Double>();
        for (var point : explain.statement(query).query(Point.class).list()) {
            answer.put(Truth.key(point.host(), point.bucket()), point.usage());
        }
        return answer;
    }

    /** Same points, same values to 1e-9 (sums in another order round differently in the last bits). */
    public static void assertSame(Map<String, Double> actual, Map<String, Double> expected) {
        assertThat(expected).isNotEmpty();
        var missing = new java.util.TreeSet<>(expected.keySet());
        missing.removeAll(actual.keySet());
        assertThat(missing).as("%d of %d points missing", missing.size(), expected.size()).isEmpty();
        assertThat(actual.keySet()).as("points").containsExactlyInAnyOrderElementsOf(expected.keySet());
        var wrong = new LinkedHashMap<String, String>();
        expected.forEach((key, usage) -> {
            if (Math.abs(actual.get(key) - usage) > 1e-9) wrong.put(key, actual.get(key) + " instead of " + usage);
        });
        assertThat(wrong).as("%d of %d points are off, e.g.", wrong.size(), expected.size()).isEmpty();
    }

    private Answers() {
    }
}
