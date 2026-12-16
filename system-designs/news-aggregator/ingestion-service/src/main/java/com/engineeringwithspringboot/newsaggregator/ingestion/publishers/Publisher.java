package com.engineeringwithspringboot.newsaggregator.ingestion.publishers;

import java.time.Instant;

/** A publisher and the state of collecting from it (columns of {@code publishers}). */
public record Publisher(String id, String name, String region, String feedUrl, Instant nextPollAt, String tier,
                        String etag, String lastModified, Instant lastPolledAt, String hubUrl, String topicUrl,
                        String pushState, String pushSecret, Instant subscribeRequestedAt, Instant leaseExpiresAt) {

    public boolean pushActive() {
        return "ACTIVE".equals(pushState);
    }
}
