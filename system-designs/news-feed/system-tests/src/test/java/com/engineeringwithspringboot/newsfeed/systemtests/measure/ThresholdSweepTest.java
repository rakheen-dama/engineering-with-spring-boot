package com.engineeringwithspringboot.newsfeed.systemtests.measure;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Episode 7: where to put the threshold. A day of a synthetic network, counted rather than run: 100,000 accounts follow
 * 100 others each, popular ones far more often; posts and feed reads per account are skewed too. Costs are in DynamoDB
 * request units, a write unit counted as five read units (the ratio of their on-demand prices).
 */
@Tag("measurement")
class ThresholdSweepTest {

    private static final int ACCOUNTS = 100_000;
    private static final int FOLLOWS_EACH = 100;
    private static final double WRITE = 5;               // in read units: one entry of under 1 KB
    private static final double FETCH = 0.5;             // an eventually consistent query of under 4 KB
    private static final double CACHE_SECONDS = 5;       // feed.celebrity-posts-ttl

    private static final List<Integer> READS_A_DAY = List.of(3, 10, 30);

    private final Random random = new Random(7);
    private final int[][] follows = new int[ACCOUNTS][];
    private final int[] followers = new int[ACCOUNTS];
    private final double[] posts = skewed(1);            // a day
    private final double[] reads = skewed(1);            // relative to the average reader

    /**
     * The same network three times, with readers who open their feed more or less often. Copying costs 5 for every post,
     * fetching 0.5 for every read: for an average pair they are even at ten reads a post.
     */
    @Test
    void sweep() throws IOException {
        makeNetwork();
        var table = new Table("threshold (followers)", "accounts fetched", "largest fan-out", "entries a day",
                "3 reads a day", "cached", "10 reads a day", "cached", "30 reads a day", "cached");
        for (int threshold : List.of(300, 1_000, 3_000, 10_000, Integer.MAX_VALUE)) {
            double entries = 0;
            int largest = 0;
            for (int a = 0; a < ACCOUNTS; a++) {
                if (followers[a] < threshold) {
                    entries += followers[a] * posts[a];
                    largest = Math.max(largest, followers[a]);
                }
            }
            double fetchesPerDailyRead = 0;
            for (int reader = 0; reader < ACCOUNTS; reader++) {
                for (int a : follows[reader]) {
                    if (followers[a] >= threshold) {
                        fetchesPerDailyRead += reads[reader];
                    }
                }
            }
            long celebrities = Arrays.stream(followers).filter(f -> f >= threshold).count();
            var cells = new ArrayList<Object>(List.of(
                    threshold == Integer.MAX_VALUE ? "none: always copy" : "%,d".formatted(threshold),
                    "%,d".formatted(celebrities), "%,d".formatted(largest), millions(entries)));
            for (int readsADay : READS_A_DAY) {
                double fetches = fetchesPerDailyRead * readsADay;
                double cached = Math.min(fetches, celebrities * 86_400 / CACHE_SECONDS);
                cells.add(millions(entries * WRITE + fetches * FETCH));
                cells.add(millions(entries * WRITE + cached * FETCH));
            }
            table.row(cells.toArray());
        }
        var best = new ArrayList<Object>(List.of("per pair (the paper)", "–", "–", "–"));
        for (int readsADay : READS_A_DAY) {
            best.add(millions(bestPerPair(readsADay)));
            best.add("–");
        }
        table.row(best.toArray());
        table.write("threshold");
    }

    /** Silberstein et al.: copy for this reader and this author if that is cheaper than fetching at every read. */
    private double bestPerPair(int readsADay) {
        double cost = 0;
        for (int reader = 0; reader < ACCOUNTS; reader++) {
            for (int a : follows[reader]) {
                cost += Math.min(posts[a] * WRITE, reads[reader] * readsADay * FETCH);
            }
        }
        return cost;
    }

    /** The account of popularity rank r is followed in proportion to 1 / r^0.9. */
    private void makeNetwork() {
        var upTo = new double[ACCOUNTS];
        double sum = 0;
        for (int rank = 0; rank < ACCOUNTS; rank++) {
            upTo[rank] = sum += Math.pow(rank + 1, -0.9);
        }
        for (int reader = 0; reader < ACCOUNTS; reader++) {
            var chosen = new HashSet<Integer>();
            while (chosen.size() < FOLLOWS_EACH) {
                int at = Arrays.binarySearch(upTo, random.nextDouble() * sum);
                int account = Math.min(at < 0 ? -at - 1 : at, ACCOUNTS - 1);
                if (account != reader && chosen.add(account)) {
                    followers[account]++;
                }
            }
            follows[reader] = chosen.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    /** Log-normal with this mean: most do little, a few do a lot. */
    private double[] skewed(double mean) {
        var values = new double[ACCOUNTS];
        Arrays.setAll(values, i -> mean * Math.exp(random.nextGaussian() - 0.5));
        return values;
    }

    private static String millions(double value) {
        return "%.1f M".formatted(value / 1e6);
    }
}
