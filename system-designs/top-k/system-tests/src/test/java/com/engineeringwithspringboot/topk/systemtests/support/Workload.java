package com.engineeringwithspringboot.topk.systemtests.support;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Views as a popularity curve gives them: video i (from 1) is viewed in proportion to 1 / i^s (Zipf), so a few
 * videos take most views, as on YouTube. Seeded: the same arguments give the same views.
 */
public final class Workload {

    private Workload() {
    }

    /**
     * {@code n} views of {@code videos} videos named {@code prefix-1 ...}, spread evenly over
     * [{@code from}, {@code from + spread}).
     */
    public static List<View> zipf(String prefix, int videos, int n, double s, long seed, Instant from,
                                  Duration spread) {
        var cumulative = new double[videos];
        double sum = 0;
        for (int i = 0; i < videos; i++) {
            sum += 1 / Math.pow(i + 1, s);
            cumulative[i] = sum;
        }
        var random = new SplittableRandom(seed);
        var views = new ArrayList<View>(n);
        long step = Math.max(1, spread.toMillis() / n);
        for (int j = 0; j < n; j++) {
            double u = random.nextDouble() * sum;
            int i = java.util.Arrays.binarySearch(cumulative, u);
            int video = i >= 0 ? i : -i - 1;
            views.add(new View(prefix + "-" + (video + 1), "u-" + random.nextInt(1_000_000),
                    from.plusMillis(j * step)));
        }
        return views;
    }
}
