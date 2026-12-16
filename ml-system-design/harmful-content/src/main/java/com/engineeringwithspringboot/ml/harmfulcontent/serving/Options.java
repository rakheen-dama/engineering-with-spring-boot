package com.engineeringwithspringboot.ml.harmfulcontent.serving;

/** The option keys a request runs with; null fields fall back to ewsb.moderation.* (the served system). */
public record Options(String trigger, String threshold, String scoring, String embeddings) {

    public static Options of(String trigger, String threshold, String scoring, String embeddings) {
        return new Options(trigger, threshold, scoring, embeddings);
    }

    Options or(Options defaults) {
        return new Options(trigger != null ? trigger : defaults.trigger,
                threshold != null ? threshold : defaults.threshold,
                scoring != null ? scoring : defaults.scoring,
                embeddings != null ? embeddings : defaults.embeddings);
    }
}
