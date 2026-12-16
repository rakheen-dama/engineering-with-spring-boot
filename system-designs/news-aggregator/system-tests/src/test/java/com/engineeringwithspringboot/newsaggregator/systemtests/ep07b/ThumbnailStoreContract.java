package com.engineeringwithspringboot.newsaggregator.systemtests.ep07b;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.newsaggregator.systemtests.support.Newsroom.Draft;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Episode 7b: storing and serving thumbnails. Every reader's feed loads them, so they must come from close to the
 * reader (the edge cache, our CDN) without each view reaching the origin; image bytes don't belong in the
 * database; and when a publisher replaces an image, readers must get the new one. {@code media.store}: db-blob ❌ |
 * by-article-key ❌ | content-hash.
 */
abstract class ThumbnailStoreContract extends SystemTest {

    /** A thumbnail as one reader loaded it: its bytes' sha256 (first 12 hex digits), and X-Cache-Status. */
    private record Load(String fingerprint, String cacheStatus) {
    }

    protected abstract String store();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.MEDIA, "media.store", store());
    }

    @Test
    void theDatabaseHoldsNoImageBytes() throws SQLException {
        var region = newRegion();
        var publisher = newPublisher(region, false, "publisher");
        newsroom.publish(publisher, List.of(Draft.titled("One"), Draft.titled("Two"), Draft.titled("Three")));
        awaitFeed(region, Duration.ofSeconds(30), articles -> articles.size() == 3
                && articles.stream().noneMatch(a -> a.get("thumbnails").isNull()));

        try (var media = system.connect(Service.MEDIA); var statement = media.createStatement();
             var rows = statement.executeQuery("SELECT coalesce(sum(octet_length(bytes)), 0) FROM thumbnail_blobs")) {
            rows.next();
            assertThat(rows.getLong(1)).as("bytes of thumbnails stored in media-service's database").isZero();
        }
    }

    @Test
    void manyReadersOfAThumbnailReachTheOriginOnce() {
        var region = newRegion();
        var publisher = newPublisher(region, false, "publisher");
        newsroom.publish(publisher, Draft.titled("Popular"));
        var large = thumbnail(awaitThumbnails(region, 1), "large");

        var loads = IntStream.range(0, 20).mapToObj(i -> load(large)).toList();

        assertThat(loads.stream().filter(l -> !"HIT".equals(l.cacheStatus())).count())
                .as("loads of one thumbnail by 20 readers that reached the origin (not served by the edge)")
                .isLessThanOrEqualTo(1);
    }

    @Test
    void aReplacedImageReachesReaders() {
        var region = newRegion();
        var publisher = newPublisher(region, false, "publisher");
        var item = newsroom.publish(publisher, Draft.titled("Picture changes"));
        var before = load(thumbnail(awaitThumbnails(region, 1), "large"));
        load(thumbnail(awaitThumbnails(region, 1), "large"));     // a second reader: the edge has it now

        newsroom.replaceImage(publisher, item.get("guid").asString());
        var after = load(thumbnail(awaitThumbnails(region, 2), "large"));

        assertThat(after.fingerprint()).as("the large thumbnail readers load after the publisher replaced the image")
                .isNotEqualTo(before.fingerprint());
    }

    /** The region's only article, once it has thumbnails made for its {@code version}. */
    private JsonNode awaitThumbnails(String region, int version) {
        return await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200))
                .until(() -> api.firstPage(region, 10), articles -> articles.size() == 1
                        && articles.getFirst().get("version").asInt() == version
                        && !articles.getFirst().get("thumbnails").isNull())
                .getFirst();
    }

    private static String thumbnail(JsonNode article, String size) {
        return article.get("thumbnails").get(size).asString();
    }

    private static Load load(String url) {
        return RestClient.create().get().uri(URI.create(url)).exchange((request, response) ->
                new Load(fingerprint(response.getBody().readAllBytes()),
                        response.getHeaders().getFirst("X-Cache-Status")));
    }

    private static String fingerprint(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
