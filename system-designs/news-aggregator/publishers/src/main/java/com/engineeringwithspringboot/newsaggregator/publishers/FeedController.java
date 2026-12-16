package com.engineeringwithspringboot.newsaggregator.publishers;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

/**
 * What the aggregator fetches: feeds (with conditional GET, RFC 9110 section 13) and images. Every request is
 * counted against the publisher, with the bytes of every body sent.
 */
@RestController
class FeedController {

    private final Newsroom newsroom;
    private final Images images;
    private final PublishersProperties properties;

    FeedController(Newsroom newsroom, Images images, PublishersProperties properties) {
        this.newsroom = newsroom;
        this.images = images;
        this.properties = properties;
    }

    @GetMapping("/p/{id}/rss")
    ResponseEntity<byte[]> feed(@PathVariable String id,
                                @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
                                @RequestHeader(value = HttpHeaders.IF_MODIFIED_SINCE, required = false)
                                String ifModifiedSince) {
        var publisher = newsroom.get(id);
        publisher.feedRequests.incrementAndGet();
        var snapshot = publisher.snapshot();
        var body = Rss.render(publisher, snapshot.items(), properties.baseUrl().toString(), "rss")
                .getBytes(StandardCharsets.UTF_8);
        var etag = "\"" + HexFormat.of().formatHex(sha256(body), 0, 8) + "\"";
        var lastModified = snapshot.lastModified().truncatedTo(ChronoUnit.SECONDS);
        // If-None-Match wins when both are sent; an invalid If-Modified-Since is ignored (RFC 9110 section 13.1).
        var since = ifModifiedSince == null ? null : parse(ifModifiedSince);
        boolean unchanged = ifNoneMatch != null ? matches(ifNoneMatch, etag)
                : since != null && !lastModified.isAfter(since);
        var headers = ResponseEntity.status(unchanged ? HttpStatus.NOT_MODIFIED : HttpStatus.OK)
                .eTag(etag).lastModified(lastModified);
        if (unchanged) {
            publisher.notModified.incrementAndGet();
            return headers.build();
        }
        publisher.feedBytes.addAndGet(body.length);
        return headers.contentType(MediaType.parseMediaType("application/rss+xml")).body(body);
    }

    /** An image; while the publisher's images are held, the request waits (a slow image host, episode 7). */
    @GetMapping("/p/{id}/images/{name}")
    ResponseEntity<byte[]> image(@PathVariable String id, @PathVariable String name) throws InterruptedException {
        var publisher = newsroom.get(id);
        publisher.imageRequests.incrementAndGet();
        var hold = publisher.imageHold.get();
        if (hold != null) {
            hold.await(properties.imageHoldMax().toMillis(), TimeUnit.MILLISECONDS);
        }
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).body(images.jpeg(name));
    }

    /** The article page a reader lands on after clicking through. */
    @GetMapping(value = "/p/{id}/articles/{slug}", produces = MediaType.TEXT_HTML_VALUE)
    String article(@PathVariable String id, @PathVariable String slug) {
        var publisher = newsroom.get(id);
        return "<html><body><h1>" + HtmlUtils.htmlEscape(publisher.name) + "</h1><p>" + HtmlUtils.htmlEscape(slug)
                + "</p></body></html>";
    }

    /** An HTTP date, or null if it isn't one. */
    private static Instant parse(String httpDate) {
        try {
            return ZonedDateTime.parse(httpDate, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** {@code If-None-Match}: {@code *}, or a list of tags compared weakly (RFC 9110 section 13.1.2). */
    private static boolean matches(String ifNoneMatch, String etag) {
        for (var tag : ifNoneMatch.split(",")) {
            var t = tag.trim();
            if (t.equals("*") || t.replaceFirst("^W/", "").equals(etag)) {
                return true;
            }
        }
        return false;
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
