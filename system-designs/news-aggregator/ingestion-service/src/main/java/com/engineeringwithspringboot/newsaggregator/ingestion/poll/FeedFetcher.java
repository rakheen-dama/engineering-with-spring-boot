package com.engineeringwithspringboot.newsaggregator.ingestion.poll;

import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionProperties;
import com.engineeringwithspringboot.newsaggregator.ingestion.egress.Egress;
import com.engineeringwithspringboot.newsaggregator.ingestion.trace.TraceContexts;
import java.time.Duration;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * GETs a feed, with a timeout per read and for the whole download, no redirects and a size cap, from an address {@link
 * Egress} allows. With validators from the last response it asks conditionally ({@code If-None-Match}, {@code
 * If-Modified-Since}; RFC 9110 section 13), and a 304 comes back with no body.
 */
@Component
class FeedFetcher {

    /**
     * A 200 has a body and the validators to send next time; a 304 has neither. {@code hub} and {@code self} come
     * from the response's {@code Link} headers, which WebSub discovery checks before the links in the document.
     */
    record Fetch(int status, byte[] body, String etag, String lastModified, String hub, String self) {
    }

    private static final Pattern LINK = Pattern.compile("<([^>]*)>\\s*;[^,]*?rel=\"?([^\";,]+)\"?");

    private final RestClient http;

    /** Larger feeds are refused: the body is read up to this many bytes and no further. */
    static final int MAX_FEED_BYTES = 5_000_000;

    private final Egress egress;
    /** The whole download's deadline: twice the per-read timeout. */
    private final Duration total;

    private final TraceContexts traces;

    FeedFetcher(IngestionProperties properties, RestClient.Builder builder, Egress egress, TraceContexts traces) {
        this.http = builder.requestFactory(Egress.noRedirects(properties.fetchTimeout())).build();
        this.egress = egress;
        this.total = properties.fetchTimeout().multipliedBy(2);
        this.traces = traces;
    }

    Fetch fetch(String feedUrl, String etag, String lastModified) {
        var uri = egress.check(feedUrl);
        return Egress.within(total, traces.wrap(() -> http.get().uri(uri)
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
                    String hub = null;
                    String self = null;
                    for (var header : response.getHeaders().getOrEmpty(HttpHeaders.LINK)) {
                        var m = LINK.matcher(header);
                        while (m.find()) {
                            for (var rel : m.group(2).trim().split("\\s+")) {
                                if (rel.equals("hub")) {
                                    hub = m.group(1);
                                } else if (rel.equals("self")) {
                                    self = m.group(1);
                                }
                            }
                        }
                    }
                    if (status == 304) {
                        return new Fetch(304, null, etag, lastModified, hub, self);
                    }
                    if (status != 200) {
                        throw new IllegalStateException("GET " + feedUrl + " answered " + status);
                    }
                    var body = Egress.read(response.getBody(), MAX_FEED_BYTES);
                    if (body.length > MAX_FEED_BYTES) {
                        throw new IllegalStateException("GET " + feedUrl + ": feed larger than " + MAX_FEED_BYTES);
                    }
                    return new Fetch(200, body, response.getHeaders().getETag(),
                            response.getHeaders().getFirst(HttpHeaders.LAST_MODIFIED), hub, self);
                })));
    }
}
