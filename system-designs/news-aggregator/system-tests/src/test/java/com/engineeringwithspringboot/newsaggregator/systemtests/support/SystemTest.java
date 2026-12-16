package com.engineeringwithspringboot.newsaggregator.systemtests.support;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import static org.awaitility.Awaitility.await;

/**
 * One system per test class: {@link #configure} chooses the options; the tests act as publishers (on the stand-in),
 * operators (registering publishers with ingestion-service) and readers (through the gateway), and assert on what
 * each reports. Each test uses its own region and publishers, so tests in one class don't see each other's articles.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SystemTest {

    protected SystemUnderTest system;
    protected Api api;
    protected Newsroom newsroom;
    protected Ingestion ingestion;

    /** The episode's options. */
    protected void configure(SystemUnderTest.Builder system) {
    }

    @BeforeAll
    void startSystem() {
        var builder = SystemUnderTest.builder();
        configure(builder);
        system = builder.start();
        api = new Api(system.uri(Service.GATEWAY));
        newsroom = new Newsroom(system.uri(Service.PUBLISHERS));
        ingestion = new Ingestion(system.uri(Service.INGESTION));
    }

    @AfterAll
    void stopSystem() {
        if (system != null) {
            system.close();
        }
    }

    /** A region no other test uses: its feed holds only this test's articles. */
    protected static String newRegion() {
        return "R" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    }

    /** A publisher in {@code region}, created on the stand-in and registered with ingestion-service. */
    protected String newPublisher(String region, boolean websub) {
        return newPublisher(region, websub, "pub");
    }

    /** A publisher named after its role in the test ({@code wire-1a2b}), for readable failures. */
    protected String newPublisher(String region, boolean websub, String role) {
        var id = role + "-" + UUID.randomUUID().toString().substring(0, 4);
        var feedUrl = newsroom.create(id, region, websub);
        ingestion.register(id, region, feedUrl);
        return id;
    }

    /** Waits until the region's whole feed satisfies {@code condition}; returns it. */
    protected List<JsonNode> awaitFeed(String region, Duration within, Predicate<List<JsonNode>> condition) {
        return await().atMost(within).pollInterval(Duration.ofMillis(100))
                .until(() -> api.scroll(region, 50), condition);
    }

    /** Waits until the titles of the region's whole feed satisfy {@code condition} (a failure lists them). */
    protected List<String> awaitTitles(String region, Duration within, Predicate<List<String>> condition) {
        return await().atMost(within).pollInterval(Duration.ofMillis(100))
                .until(() -> api.scroll(region, 50).stream().map(a -> a.get("title").asString()).toList(), condition);
    }

    /**
     * Waits until feed-service has received {@code count} articles of the region, and (with the precomputed feed)
     * its region's feed in Redis holds them too, as its replica reads see it; without reading the feed (a cache
     * filled by an early read would keep what it saw).
     */
    protected void awaitReceived(String region, int count) {
        var feed = RestClient.create(system.uri(Service.FEED).toString());
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).until(() -> {
            var counts = feed.get().uri("/internal/regions/{region}/count", region).retrieve().body(JsonNode.class);
            long cached = counts.get("cached").asLong();
            return counts.get("articles").asInt() >= count
                    && (cached < 0 || cached >= Math.min(count, counts.get("cacheSize").asInt()));
        });
    }

    /** feed-service's count of feed reads that went to Postgres. */
    protected long databaseQueries() {
        return RestClient.create(system.uri(Service.FEED).toString()).get().uri("/internal/stats")
                .retrieve().body(JsonNode.class).get("databaseQueries").asLong();
    }
}
