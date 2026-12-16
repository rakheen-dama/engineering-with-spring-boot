package com.engineeringwithspringboot.newsaggregator.ingestion.poll;

import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionProperties;
import com.engineeringwithspringboot.newsaggregator.ingestion.egress.Egress;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * GETs a feed, with a timeout, no redirects and a size cap, from an address {@link Egress} allows. With validators
 * from the last response it asks conditionally ({@code If-None-Match}, {@code If-Modified-Since}; RFC 9110 section
 * 13), and a 304 comes back with no body.
 */
@Component
class FeedFetcher {

    /** A 200 has a body and the validators to send next time; a 304 has neither. */
    record Fetch(int status, byte[] body, String etag, String lastModified) {
    }

    private final RestClient http;

    /** Larger feeds are refused: the body is read up to this many bytes and no further. */
    static final int MAX_FEED_BYTES = 5_000_000;

    private final Egress egress;

    FeedFetcher(IngestionProperties properties, RestClient.Builder builder, Egress egress) {
        this.http = builder.requestFactory(Egress.noRedirects(properties.fetchTimeout())).build();
        this.egress = egress;
    }

    Fetch fetch(String feedUrl, String etag, String lastModified) {
        return http.get().uri(egress.check(feedUrl))
                .headers(h -> {
                    if (etag != null) {
                        h.set(HttpHeaders.IF_NONE_MATCH, etag);
                    }
                    if (lastModified != null) {
                        h.set(HttpHeaders.IF_MODIFIED_SINCE, lastModified);
                    }
                })
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    if (status == 304) {
                        return new Fetch(304, null, etag, lastModified);
                    }
                    if (status != 200) {
                        throw new IllegalStateException("GET " + feedUrl + " answered " + status);
                    }
                    var body = response.getBody().readNBytes(MAX_FEED_BYTES + 1);
                    if (body.length > MAX_FEED_BYTES) {
                        throw new IllegalStateException("GET " + feedUrl + ": feed larger than " + MAX_FEED_BYTES);
                    }
                    return new Fetch(200, body, response.getHeaders().getETag(),
                            response.getHeaders().getFirst(HttpHeaders.LAST_MODIFIED));
                });
    }
}
