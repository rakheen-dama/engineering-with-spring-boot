package com.engineeringwithspringboot.ml.harmfulcontent.web;

import com.engineeringwithspringboot.ml.harmfulcontent.store.Creator;
import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Moderation;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Moderation.Decision;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Options;
import java.util.NoSuchElementException;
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
 * Writes into the online store as things happen, and moderates. Times are epoch seconds. Every option is a request
 * parameter; one left out takes its ewsb.moderation.* default (the served system).
 * <pre>
 * POST /creators              {"id","followers","createdAt","graphEmbedding":[24 floats]}
 * POST /posts                 {"id","creator","uploadedAt","text":[32],"image":[32]}           -> decision
 * POST /posts/{id}/activity   {"at","views","reports","negatives"} (new since the last update)  -> decision
 * GET  /posts/{id}            counters, removal, score requests and model runs
 *   ?trigger=on-create|retrigger &threshold=per-score|sequence &scoring=heavy-only|light-only|cascade
 *   &embeddings=no-cache|content-cache
 * </pre>
 */
@RestController
public class ModerationEndpoints {

    public record CreatorIn(String id, long followers, long createdAt, float[] graphEmbedding) {}

    public record PostIn(String id, String creator, long uploadedAt, float[] text, float[] image) {}

    public record ActivityIn(long at, long views, long reports, long negatives) {}

    public record PostOut(String id, long views, long reports, long negatives, Long removedAt, long scoreRequests,
                          long heavyRuns, long lightRuns) {}

    private final Moderation moderation;
    private final OnlineStore store;

    public ModerationEndpoints(Moderation moderation, OnlineStore store) {
        this.moderation = moderation;
        this.store = store;
    }

    @PostMapping("/creators")
    @ResponseStatus(HttpStatus.CREATED)
    public void creator(@RequestBody CreatorIn in) {
        moderation.registerCreator(new Creator(in.id(), in.followers(), in.createdAt(), in.graphEmbedding()));
    }

    @PostMapping("/posts")
    public Decision upload(@RequestBody PostIn in, @RequestParam(required = false) String trigger,
                           @RequestParam(required = false) String threshold,
                           @RequestParam(required = false) String scoring,
                           @RequestParam(required = false) String embeddings) {
        return moderation.upload(in.id(), in.creator(), in.uploadedAt(), in.text(), in.image(),
                Options.of(trigger, threshold, scoring, embeddings));
    }

    @PostMapping("/posts/{id}/activity")
    public Decision activity(@PathVariable String id, @RequestBody ActivityIn in,
                             @RequestParam(required = false) String trigger,
                             @RequestParam(required = false) String threshold,
                             @RequestParam(required = false) String scoring,
                             @RequestParam(required = false) String embeddings) {
        return moderation.activity(id, in.at(), in.views(), in.reports(), in.negatives(),
                Options.of(trigger, threshold, scoring, embeddings));
    }

    @GetMapping("/posts/{id}")
    public PostOut post(@PathVariable String id) {
        Post p = store.post(id);
        return new PostOut(p.id(), p.views(), p.reports(), p.negatives(), p.removedAt(), p.requests(), p.heavyCalls(),
                p.lightCalls());
    }

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notFound(NoSuchElementException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
