package com.engineeringwithspringboot.ml.harmfulcontent.store;

/**
 * A post as the store holds it: content, cumulative behaviour counters, and what moderation did. {@code removedAt}
 * is null while the post is live. {@code requests}, {@code heavyCalls} and {@code lightCalls} count the scores asked
 * for it and the model runs they took. {@code scoresDue} counts scores that became due, {@code scoresDone} is the
 * highest of those a recorded score covered.
 */
public record Post(String id, String creator, long uploadedAt, float[] text, float[] image, long views,
                   long reports, long negatives, Long removedAt, long requests, long heavyCalls, long lightCalls,
                   long scoresDue, long scoresDone) {

    /** A score became due and none recorded since covers it (it failed, or is still running). */
    public boolean pendingScore() {
        return scoresDue > scoresDone;
    }

    public boolean removed() {
        return removedAt != null;
    }
}
