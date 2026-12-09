package com.engineeringwithspringboot.timescaledb.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Query;
import com.engineeringwithspringboot.timescaledb.rollup.Point;
import java.util.LinkedHashMap;
import java.util.Map;

/** A chart query's points, keyed like {@link Truth}, and the check that they are the fleet's. */
public final class Answers {

    /** Fails on a point charted twice: a map would keep only the last one and hide the extra row. */
    public static Map<String, Double> chart(Explain explain, Query query) {
        var answer = new LinkedHashMap<String, Double>();
        for (var point : explain.statement(query).query(Point.class).list()) {
            var key = Truth.key(point.host(), point.bucket());
            assertThat(answer.put(key, point.usage())).as("point charted twice: %s", key).isNull();
        }
        return answer;
    }

    /**
     * Same points, same finite values to 1e-9 (sums in another order round differently in the last bits). NaN must
     * fail on its own: every comparison with it is false, so it would pass the tolerance check.
     */
    public static void assertSame(Map<String, Double> actual, Map<String, Double> expected) {
        assertThat(expected).isNotEmpty();
        var missing = new java.util.TreeSet<>(expected.keySet());
        missing.removeAll(actual.keySet());
        assertThat(missing).as("%d of %d points missing", missing.size(), expected.size()).isEmpty();
        assertThat(actual.keySet()).as("points").containsExactlyInAnyOrderElementsOf(expected.keySet());
        var wrong = new LinkedHashMap<String, String>();
        expected.forEach((key, usage) -> {
            double value = actual.get(key);
            if (!Double.isFinite(value) || Math.abs(value - usage) > 1e-9) wrong.put(key, value + " instead of " + usage);
        });
        assertThat(wrong).as("%d of %d points are off, e.g.", wrong.size(), expected.size()).isEmpty();
    }

    private Answers() {
    }
}
