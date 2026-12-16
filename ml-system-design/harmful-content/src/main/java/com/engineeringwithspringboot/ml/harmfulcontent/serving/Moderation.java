package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.ContentEncoder;
import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureParams;
import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureSpec;
import com.engineeringwithspringboot.ml.harmfulcontent.model.HarmHead;
import com.engineeringwithspringboot.ml.harmfulcontent.model.LightModel;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Creator;
import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore;
import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore.Activity;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * The moderation flow. An upload or an activity update goes into the online store; the trigger policy decides
 * whether that's worth a score; the scoring option runs the models; a score at or above the threshold removes the
 * post, and a removed post stops being served (its counters stop).
 */
@Service
public class Moderation {

    /** What happened to a request. {@code score} and {@code threshold} are null when nothing was scored. */
    public record Decision(String post, Action action, Double score, Double threshold) {}

    public enum Action { REMOVED, KEPT, NOT_SCORED, ALREADY_REMOVED }

    /** A post at a moment, the way the served model sees it (the parity test compares it with Python's). */
    public record Explanation(float[] columns, float[] embedding, double harmLogit, double lightScore) {}

    private final OnlineStore store;
    private final Vectorizer vectorizer;
    private final Map<String, TriggerPolicy> triggers;
    private final Map<String, RemovalThreshold> thresholds;
    private final Map<String, Scoring> scorings;
    private final Map<String, EmbeddingSource> embeddings;
    private final ContentEncoder encoder;
    private final HarmHead head;
    private final LightModel light;
    private final Options defaults;
    private final int textDim;
    private final int imageDim;
    private final int graphDim;

    public Moderation(OnlineStore store, Vectorizer vectorizer, FeatureSpec spec, FeatureParams params,
                      Map<String, TriggerPolicy> triggers,
                      Map<String, RemovalThreshold> thresholds, Map<String, Scoring> scorings,
                      Map<String, EmbeddingSource> embeddings, ContentEncoder encoder, HarmHead head, LightModel light,
                      @Value("${ewsb.moderation.trigger}") String trigger,
                      @Value("${ewsb.moderation.threshold}") String threshold,
                      @Value("${ewsb.moderation.scoring}") String scoring,
                      @Value("${ewsb.moderation.embeddings}") String embedding) {
        this.store = store;
        this.vectorizer = vectorizer;
        this.triggers = triggers;
        this.thresholds = thresholds;
        this.scorings = scorings;
        this.embeddings = embeddings;
        this.encoder = encoder;
        this.head = head;
        this.light = light;
        this.defaults = new Options(trigger, threshold, scoring, embedding);
        this.textDim = params.textDim();
        this.imageDim = params.imageDim();
        this.graphDim = spec.passthroughWidth("creator.graph_embedding");
        resolve(defaults);   // fail at startup on a misspelt default
    }

    /** Rejects a vector of the wrong width before anything is stored: it would fail every score of the creator. */
    public void registerCreator(Creator creator) {
        checkWidth("graphEmbedding", creator.graphEmbedding(), graphDim);
        store.registerCreator(creator);
    }

    /**
     * Stores the post; scores it at upload if the trigger policy says so. Uploading the same post again (same creator,
     * same time) completes an upload-time score that failed, as long as no score was ever recorded for it (a later,
     * activity-time score that failed is completed by the next activity update, at its own time). Anything else under
     * a taken id is rejected.
     */
    public Decision upload(String post, String creator, long uploadedAt, float[] text, float[] image, Options options) {
        checkWidth("text", text, textDim);
        checkWidth("image", image, imageDim);
        Resolved o = resolve(options);
        if (!store.uploadPost(post, creator, uploadedAt, text, image, o.trigger.onUpload())) {
            Post existing = store.post(post);
            if (existing.pendingScore() && existing.requests() == 0 && existing.creator().equals(creator)
                    && existing.uploadedAt() == uploadedAt) {
                return score(post, uploadedAt, o);
            }
            throw new IllegalArgumentException("post " + post + " exists");
        }
        return o.trigger.onUpload() ? score(post, uploadedAt, o) : new Decision(post, Action.NOT_SCORED, null, null);
    }

    /**
     * Adds views, reports and negative reactions that arrived by {@code at}; scores again if a milestone passed, or
     * if an earlier score is still pending (it failed). An update with all zeros only completes a pending score.
     * The counters and the score they make due are written in one step: the trigger policy decides on the counters as
     * read, and the write goes through only if no other update moved them meanwhile (else read and decide again).
     */
    public Decision activity(String post, long at, long views, long reports, long negatives, Options options) {
        if (views < 0 || reports < 0 || negatives < 0) {
            throw new IllegalArgumentException("activity counts can't be negative");
        }
        Resolved o = resolve(options);
        while (true) {
            OnlineStore.Counters before = store.counters(post);
            if (before.removed()) return new Decision(post, Action.ALREADY_REMOVED, null, null);
            var a = new Activity(before.views(), before.reports(), before.negatives(), before.views() + views,
                    before.reports() + reports, before.negatives() + negatives);
            var r = store.addActivity(post, before, views, reports, negatives, o.trigger.onActivity(a));
            switch (r.applied()) {
                case CHANGED_MEANWHILE -> { continue; }
                case REMOVED -> { return new Decision(post, Action.ALREADY_REMOVED, null, null); }
                case ADDED -> {
                    return r.pendingScore() ? score(post, at, o) : new Decision(post, Action.NOT_SCORED, null, null);
                }
            }
        }
    }

    public Explanation explain(String postId, long at) {
        Post post = store.post(postId);
        float[] columns = vectorizer.columns(store.creator(post.creator()), post, at);
        float[] embedding = encoder.encode(post.text(), post.image());
        return new Explanation(columns, embedding, head.harmLogit(embedding, columns),
                light.score(post.text(), post.image(), columns));
    }

    private Decision score(String postId, long at, Resolved o) {
        Post post = store.post(postId);
        float[] columns = vectorizer.columns(store.creator(post.creator()), post, at);
        Scoring.Score s = o.scoring.score(post, columns, o.threshold, o.embeddings);
        store.recordScore(postId, post.scoresDue(), s.heavy(), s.light(), s.remove() ? at : null);
        return new Decision(postId, s.remove() ? Action.REMOVED : Action.KEPT, s.value(), s.threshold());
    }

    private record Resolved(TriggerPolicy trigger, RemovalThreshold threshold, Scoring scoring,
                            EmbeddingSource embeddings) {}

    private Resolved resolve(Options options) {
        Options o = (options == null ? defaults : options.or(defaults));
        return new Resolved(pick(triggers, o.trigger(), "trigger"), pick(thresholds, o.threshold(), "threshold"),
                pick(scorings, o.scoring(), "scoring"), pick(embeddings, o.embeddings(), "embeddings"));
    }

    private static void checkWidth(String name, float[] vector, int width) {
        if (vector == null || vector.length != width) {
            throw new IllegalArgumentException("%s needs %d values, got %s"
                    .formatted(name, width, vector == null ? "none" : vector.length));
        }
    }

    private static <T> T pick(Map<String, T> beans, String key, String option) {
        T bean = beans.get(key);
        if (bean == null) throw new IllegalArgumentException("unknown " + option + " '" + key + "', one of " + beans.keySet());
        return bean;
    }
}
