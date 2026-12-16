package com.engineeringwithspringboot.ml.harmfulcontent.support;

import com.engineeringwithspringboot.ml.harmfulcontent.model.ModelCalls;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Moderation;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Moderation.Action;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Options;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Floats;
import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Component;

/**
 * Replays the test-week sample through {@link Moderation} with one option combination, from an empty store: creators
 * register, each post uploads, then its activity updates arrive in time order until it is removed. Posts are
 * independent, so they run in parallel; posts with the same content run one after the other (so a cached embedding
 * is never computed twice by a race).
 */
@Component
public class Replayer {

    /** What one post went through. */
    public record Outcome(ReplayData.Post post, Post state, String contentKey) {}

    /** The contracts' numbers, weighted like Python's (weights only matter for posts no option removes). */
    public record Result(List<Outcome> outcomes, double precision, double recall, double harmfulViewsServed,
                         long requests, long heavyCalls, long encoderRuns, int distinctContentsScored,
                         Set<String> removed) {

        public String describe() {
            return ("precision %.3f, recall %.3f, harmful views served %.3f, heavy model on %d of %d score requests "
                    + "(%.1f%%), encoder runs %d for %d distinct contents scored by the heavy model")
                    .formatted(precision, recall, harmfulViewsServed, heavyCalls, requests,
                            100.0 * heavyCalls / Math.max(requests, 1), encoderRuns, distinctContentsScored);
        }
    }

    private static final int PARALLEL = 32;

    private final Moderation moderation;
    private final OnlineStore store;
    private final ModelCalls calls;
    private final RedisCommands<String, String> redis;

    public Replayer(Moderation moderation, OnlineStore store, ModelCalls calls, RedisCommands<String, String> redis) {
        this.moderation = moderation;
        this.store = store;
        this.calls = calls;
        this.redis = redis;
    }

    public Result run(Options options) throws IOException, InterruptedException, ExecutionException {
        ReplayData data = ReplayData.load();
        redis.flushall();
        calls.reset();
        data.creators().forEach(moderation::registerCreator);

        Map<String, List<ReplayData.Post>> byContent = new LinkedHashMap<>();
        for (ReplayData.Post p : data.posts()) {
            byContent.computeIfAbsent(contentKey(p), k -> new ArrayList<>()).add(p);
        }
        Semaphore slots = new Semaphore(PARALLEL);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<?>>();
            for (List<ReplayData.Post> group : byContent.values()) {
                futures.add(executor.submit(() -> {
                    slots.acquire();
                    try {
                        for (ReplayData.Post p : group) play(p, options);
                    } finally {
                        slots.release();
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) f.get();
        }

        var outcomes = new ArrayList<Outcome>();
        for (ReplayData.Post p : data.posts()) outcomes.add(new Outcome(p, store.post(p.id()), contentKey(p)));
        return summarize(outcomes, calls.encoderRuns());
    }

    private void play(ReplayData.Post p, Options options) {
        moderation.upload(p.id(), p.creator(), p.uploadedAt(), p.text(), p.image(), options);
        for (ReplayData.Event e : p.events()) {
            var d = moderation.activity(p.id(), e.at(), e.views(), e.reports(), e.negatives(), options);
            if (d.action() == Action.ALREADY_REMOVED) break;
        }
    }

    private static Result summarize(List<Outcome> outcomes, long encoderRuns) {
        double tp = 0, removedWeight = 0, harmfulWeight = 0, harmfulServed = 0, harmfulFinal = 0;
        long requests = 0, heavy = 0;
        Set<String> scoredContents = new HashSet<>();
        Set<String> removed = new TreeSet<>();
        for (Outcome o : outcomes) {
            ReplayData.Post p = o.post();
            Post s = o.state();
            int w = p.weight();
            if (s.removed()) {
                removed.add(p.id());
                removedWeight += w;
                if (p.harmful()) tp += w;
            }
            if (p.harmful()) {
                harmfulWeight += w;
                harmfulServed += s.views();
                harmfulFinal += p.finalViews();
            }
            requests += w * s.requests();
            heavy += w * s.heavyCalls();
            if (s.heavyCalls() > 0) scoredContents.add(o.contentKey());
        }
        return new Result(outcomes, removedWeight == 0 ? 1.0 : tp / removedWeight, tp / harmfulWeight,
                harmfulServed / harmfulFinal, requests, heavy, encoderRuns, scoredContents.size(), removed);
    }

    private static String contentKey(ReplayData.Post p) {
        return Base64.getEncoder().encodeToString(Floats.bytes(p.text(), p.image()));
    }
}
