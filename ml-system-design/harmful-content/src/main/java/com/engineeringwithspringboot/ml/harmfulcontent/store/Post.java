package com.engineeringwithspringboot.ml.harmfulcontent.store;

/**
 * A post as the store holds it: content, cumulative behaviour counters, and what moderation did. {@code removedAt}
 * is null while the post is live. {@code requests}, {@code heavyCalls} and {@code lightCalls} count the scores asked
 * for it and the model runs they took. {@code pendingScore}: a score was due and hasn't been recorded yet.
 */
public record Post(String id, String creator, long uploadedAt, float[] text, float[] image, long views,
                   long reports, long negatives, Long removedAt, long requests, long heavyCalls, long lightCalls,
                   boolean pendingScore) {

    public boolean removed() {
        return removedAt != null;
    }
}
