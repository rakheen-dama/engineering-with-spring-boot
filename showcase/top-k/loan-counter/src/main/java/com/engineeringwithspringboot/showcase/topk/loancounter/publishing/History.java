package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** What this instance published in the last minute, for "per second" and "in the last minute". Used by one thread. */
final class History {

    private static final Duration A_MINUTE = Duration.ofSeconds(60);
    private static final Duration RATE_OVER = Duration.ofSeconds(10);

    /** @param shards in order */
    private record Sample(Instant at, List<Tally> shards) {

        Tally all() {
            return shards.stream().reduce(Tally.NOTHING, Tally::plus);
        }

        Duration age(Instant now) {
            return Duration.between(at, now);
        }
    }

    /** What a shard counts and writes in a second, to one decimal. */
    record Rate(double loans, double rows) {

        static final Rate NONE = new Rate(0, 0);

        private static Rate of(Tally difference, Duration time) {
            return new Rate(perSecond(difference.loans(), time), perSecond(difference.rowUpdates(), time));
        }

        private static double perSecond(long number, Duration time) {
            return Math.round(number * 10_000.0 / time.toMillis()) / 10.0;
        }
    }

    private final Deque<Sample> samples = new ArrayDeque<>();
    private long lastRevision;
    private boolean lastWasOurs;

    /** A revision was drawn. If the one before it wasn't ours, somebody else has published since, or tried to. */
    void drew(long revision) {
        lastWasOurs &= revision == lastRevision + 1;
        lastRevision = revision;
    }

    /** Everything of a publication has been taken. */
    void published(Instant at, List<Tally> shards) {
        samples.addLast(new Sample(at, shards));
        lastWasOurs = true;
        while (samples.size() > 1 && samples.getFirst().age(at).compareTo(A_MINUTE) > 0) {
            samples.removeFirst();
        }
    }

    /** What came since the last publication. Nothing if that wasn't this instance's: then it doesn't know. */
    Tally sinceTheLast(List<Tally> shards) {
        return lastWasOurs ? new Sample(Instant.EPOCH, shards).all().minus(samples.getLast().all()) : Tally.NOTHING;
    }

    /** Requests that were repeats, in the last 60 s or since this instance began to publish. */
    long repeatsInTheLastMinute(Instant now, List<Tally> shards) {
        var oldest = samples.stream().filter(sample -> sample.age(now).compareTo(A_MINUTE) <= 0).findFirst();
        return oldest.map(sample -> new Sample(now, shards).all().minus(sample.all()).repeats()).orElse(0L);
    }

    /** Over the time since the publication about 10 s ago. */
    Rate rate(int shard, Instant now, Tally tally) {
        Sample base = null;
        for (var sample : samples) {
            var age = sample.age(now);
            if (age.compareTo(RATE_OVER.multipliedBy(2)) <= 0 && age.isPositive() && (base == null || age.compareTo(RATE_OVER) >= 0)) {
                base = sample;
            }
        }
        return base == null ? Rate.NONE : Rate.of(tally.minus(base.shards().get(shard)), base.age(now));
    }
}
