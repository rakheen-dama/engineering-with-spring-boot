package com.engineeringwithspringboot.topk.ingest;

import java.util.List;

/** Episode 11: how a request's views go to Kafka. Returns once Kafka has all of them, or throws. */
interface ViewSender {

    /** @param requestKey the request's {@code Idempotency-Key} and a fingerprint of its views (never null) */
    void send(List<ViewEvent> views, String requestKey);

    /** Does what the first send would otherwise have to do first; sends nothing. Throws if Kafka doesn't answer. */
    void warmUp();

    /** The request's views are not (all) recorded: answered 503, and the player sends the request again. */
    final class NotRecorded extends RuntimeException {
        NotRecorded(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
