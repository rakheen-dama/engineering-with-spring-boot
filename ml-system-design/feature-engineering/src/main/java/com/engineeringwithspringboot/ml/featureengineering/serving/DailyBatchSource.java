package com.engineeringwithspringboot.ml.featureengineering.serving;

import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec.Count;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec.Decayed;
import com.engineeringwithspringboot.ml.featureengineering.store.OnlineStore;
import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Episode 1, the ❌ for a fast signal: a nightly job computes every post's inputs and the server reads that
 * snapshot until the next run. A post uploaded since the last run has no behaviour in the batch yet (its counts
 * read 0). A one-hour report window computed at midnight says nothing about the afternoon.
 */
@Component("daily-batch")
public class DailyBatchSource implements FeatureSource {

    private static final Logger log = LoggerFactory.getLogger(DailyBatchSource.class);

    private final OnlineStore store;
    private final RedisCommands<String, String> redis;
    private final FeatureSpec spec;

    public DailyBatchSource(OnlineStore store, RedisCommands<String, String> redis, FeatureSpec spec) {
        this.store = store;
        this.redis = redis;
        this.spec = spec;
    }

    /** The nightly job: snapshot every post's inputs as of {@code at}. */
    public int run(long at) {
        int posts = 0;
        for (String post : store.posts()) {
            var snapshot = new HashMap<String, String>();
            try {
                store.read(post, at).values().forEach((name, value) -> snapshot.put(name, Double.toString(value)));
            } catch (RuntimeException e) {   // one bad record (e.g. a post whose creator was never registered)
                log.warn("daily batch skipped post {}: {}", post, e.getMessage());
                continue;
            }
            // Written aside, then swapped in with RENAME (atomic, replaces the old one): a read never sees the key
            // missing between the two, and a failed write leaves the previous snapshot in place.
            String next = snapshotKey(post) + ":next";
            redis.del(next);
            redis.hset(next, snapshot);
            redis.rename(next, snapshotKey(post));
            posts++;
        }
        return posts;
    }

    @Override
    public RawInputs read(String post, long at) {
        Map<String, String> snapshot = redis.hgetall(snapshotKey(post));
        if (snapshot.isEmpty()) {
            RawInputs live = store.read(post, at);               // what upload wrote: the post, its creator
            for (var e : spec.inputs().entrySet()) {
                if (e.getValue() instanceof Count || e.getValue() instanceof Decayed) live = live.with(e.getKey(), 0.0);
            }
            return live;
        }
        var values = new HashMap<String, Double>();
        snapshot.forEach((name, value) -> values.put(name, Double.valueOf(value)));
        return new RawInputs(values);
    }

    private static String snapshotKey(String post) {
        return "fe:snapshot:" + post;
    }
}
