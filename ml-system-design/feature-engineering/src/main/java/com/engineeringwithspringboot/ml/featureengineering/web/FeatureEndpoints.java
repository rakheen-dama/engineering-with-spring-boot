package com.engineeringwithspringboot.ml.featureengineering.web;

import com.engineeringwithspringboot.ml.featureengineering.model.FeatureParams;
import com.engineeringwithspringboot.ml.featureengineering.serving.DailyBatchSource;
import com.engineeringwithspringboot.ml.featureengineering.serving.Scorer;
import com.engineeringwithspringboot.ml.featureengineering.store.OnlineStore;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Writes into the online store as things happen, and scores a post. Times are epoch seconds; {@code at} defaults
 * to now.
 * <pre>
 * POST /creators                {"id","followers","createdAt","device"}
 * POST /posts                   {"id","creator","uploadedAt","contentScore"}
 * POST /posts/{id}/events       {"kind":"view"|"report","at"}
 * POST /creators/{id}/decisions {"removed":true|false}
 * POST /batch/run?at=           the nightly job of the daily-batch source
 * GET  /posts/{id}/score?at=&source=streaming|daily-batch&guard=unguarded|guarded&features=shared-spec|duplicated
 * </pre>
 */
@RestController
public class FeatureEndpoints {

    public record CreatorIn(String id, long followers, long createdAt, String device) {}

    public record PostIn(String id, String creator, long uploadedAt, Double contentScore) {}

    public record EventIn(String kind, Long at) {}

    public record DecisionIn(boolean removed) {}

    public record ScoreOut(double probability, boolean flagged, Map<String, Float> columns, Map<String, Double> inputs) {}

    private static final Set<String> KINDS = Set.of("view", "report");

    private final OnlineStore store;
    private final DailyBatchSource dailyBatch;
    private final Scorer scorer;
    private final FeatureParams params;

    public FeatureEndpoints(OnlineStore store, DailyBatchSource dailyBatch, Scorer scorer, FeatureParams params) {
        this.store = store;
        this.dailyBatch = dailyBatch;
        this.scorer = scorer;
        this.params = params;
    }

    @PostMapping("/creators")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void creator(@RequestBody CreatorIn in) {
        required("id", in.id());
        required("device", in.device());
        store.registerCreator(in.id(), in.followers(), in.createdAt(), in.device());
    }

    @PostMapping("/posts")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void post(@RequestBody PostIn in) {
        required("id", in.id());
        required("creator", in.creator());
        store.uploadPost(in.id(), in.creator(), in.uploadedAt(), in.contentScore());
    }

    @PostMapping("/posts/{id}/events")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void event(@PathVariable String id, @RequestBody EventIn in) {
        if (in.kind() == null || !KINDS.contains(in.kind())) {   // Set.of(...).contains(null) throws
            throw new IllegalArgumentException("kind is one of " + KINDS);
        }
        store.recordEvent(id, in.kind(), in.at() == null ? now() : in.at(), UUID.randomUUID().toString());
    }

    @PostMapping("/creators/{id}/decisions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decision(@PathVariable String id, @RequestBody DecisionIn in) {
        store.recordDecision(id, in.removed());
    }

    @PostMapping("/batch/run")
    public Map<String, Integer> batch(@RequestParam(required = false) Long at) {
        return Map.of("posts", dailyBatch.run(at == null ? now() : at));
    }

    @GetMapping("/posts/{id}/score")
    public ScoreOut score(@PathVariable String id, @RequestParam(required = false) Long at,
                          @RequestParam(defaultValue = "streaming") String source,
                          @RequestParam(defaultValue = "unguarded") String guard,
                          @RequestParam(defaultValue = "shared-spec") String features) {
        long t = at == null ? now() : at;
        Scorer.Score s = "shared-spec".equals(features) ? scorer.score(id, t, source, guard) : scorer.scoreWith(features, id, t);
        var columns = new LinkedHashMap<String, Float>();
        for (int i = 0; i < s.columns().length; i++) columns.put(params.columns().get(i), s.columns()[i]);
        return new ScoreOut(s.probability(), s.flagged(), columns, s.inputs() == null ? null : s.inputs().values());
    }

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notFound(NoSuchElementException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    private static void required(String field, String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
    }

    private static long now() {
        return Instant.now().getEpochSecond();
    }
}
