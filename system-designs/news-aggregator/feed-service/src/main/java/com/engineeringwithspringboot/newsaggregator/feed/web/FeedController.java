package com.engineeringwithspringboot.newsaggregator.feed.web;

import com.engineeringwithspringboot.newsaggregator.feed.FeedProperties;
import com.engineeringwithspringboot.newsaggregator.feed.article.ReadModel;
import com.engineeringwithspringboot.newsaggregator.feed.cache.FeedCache;
import com.engineeringwithspringboot.newsaggregator.feed.read.BadRequest;
import com.engineeringwithspringboot.newsaggregator.feed.read.FeedReader;
import com.engineeringwithspringboot.newsaggregator.feed.read.FeedStats;
import com.engineeringwithspringboot.newsaggregator.feed.read.Page;
import io.lettuce.core.RedisException;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The readers' API (through the gateway): a region's feed, page by page, and the click-through to the publisher.
 * Spec: {@code contracts/openapi/feed-service.yaml}.
 */
@RestController
class FeedController {

    private final FeedReader reader;
    private final ReadModel articles;
    private final FeedStats stats;
    private final FeedCache cache;
    private final FeedProperties properties;

    FeedController(FeedReader reader, ReadModel articles, FeedStats stats, FeedCache cache,
                   FeedProperties properties) {
        this.reader = reader;
        this.articles = articles;
        this.stats = stats;
        this.cache = cache;
        this.properties = properties;
    }

    @GetMapping("/feed")
    Page feed(@RequestParam String region, @RequestParam(defaultValue = "20") int limit,
              @RequestParam(required = false) String cursor) {
        if (limit < 1 || limit > 100) {
            throw new BadRequest("limit must be between 1 and 100");
        }
        return reader.read(region, limit, cursor == null || cursor.isBlank() ? null : cursor);
    }

    /** A click: the reader's browser goes on to the publisher's page. */
    @GetMapping("/articles/{id}")
    ResponseEntity<Void> click(@PathVariable UUID id) {
        return articles.link(id)
                .map(link -> ResponseEntity.status(HttpStatus.FOUND).location(URI.create(link)).<Void>build())
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** What reads have cost so far. Internal: the gateway doesn't route it. */
    @GetMapping("/internal/stats")
    Map<String, Long> stats() {
        return Map.of("databaseQueries", stats.databaseQueries());
    }

    /**
     * How many articles of a region this service has received, and how many its precomputed feed holds (-1 with the
     * other cache options), as the instance's Redis reads see it. Internal.
     */
    @GetMapping("/internal/regions/{region}/count")
    Map<String, Object> count(@PathVariable String region) {
        long cached = properties.cache() == FeedProperties.Cache.PRECOMPUTED
                ? cache.size(cache.precomputed(region)) : -1;
        return Map.of("articles", articles.count(region), "cached", cached, "cacheSize", properties.cacheSize());
    }

    /** Redis unreachable or too slow (its command timeout): the feed is unavailable, and says so. */
    @ExceptionHandler(RedisException.class)
    ProblemDetail unavailable(RedisException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "feed unavailable: " + e.getMessage());
    }

    /** Only this service's own validation: an IllegalArgumentException from a reader is a fault, answered 500. */
    @ExceptionHandler(BadRequest.class)
    ProblemDetail badRequest(BadRequest e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
