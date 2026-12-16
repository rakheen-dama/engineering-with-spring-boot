package com.engineeringwithspringboot.newsaggregator.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsaggregator.systemtests.support.Infra;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Newsroom.Draft;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemTest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * Episode 1: the high-level design, end to end. A publisher publishes; ingestion-service polls its feed and
 * publishes the articles; feed-service serves them, newest first, in the publisher's region; a click goes on to
 * the publisher's page; media-service's thumbnails show up, served through the edge cache.
 */
class BaselineTest extends SystemTest {

    @Test
    void publishedArticlesReachTheirRegionsFeedNewestFirst() {
        var region = newRegion();
        var publisher = newPublisher(region, false);
        var elsewhere = newPublisher(newRegion(), false);
        var start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        newsroom.publish(publisher, List.of(Draft.at("Older", start.minusSeconds(120)),
                Draft.at("Newest", start), Draft.at("Middle", start.minusSeconds(60))));
        newsroom.publish(elsewhere, Draft.titled("Somewhere else"));

        var feed = awaitFeed(region, Duration.ofSeconds(20), articles -> articles.size() == 3);

        assertThat(feed).extracting(a -> a.get("title").asString()).containsExactly("Newest", "Middle", "Older");
        assertThat(feed).allSatisfy(a -> assertThat(a.get("region").asString()).isEqualTo(region));
    }

    @Test
    void aClickGoesOnToThePublishersPage() {
        var region = newRegion();
        var publisher = newPublisher(region, false);
        var item = newsroom.publish(publisher, Draft.titled("Read me"));

        var article = awaitFeed(region, Duration.ofSeconds(20), articles -> articles.size() == 1).getFirst();
        var click = api.click(article.get("id").asString());

        assertThat(click.status()).isEqualTo(302);
        assertThat(click.location()).as("the publisher's page, without the feed's tracking parameters")
                .endsWith("/p/" + publisher + "/articles/" + item.get("slug").asString());
    }

    @Test
    void thumbnailsInThreeSizesAreServedThroughTheEdge() throws IOException {
        var region = newRegion();
        var publisher = newPublisher(region, false);
        newsroom.publish(publisher, Draft.titled("With a picture"));

        var article = awaitFeed(region, Duration.ofSeconds(30),
                articles -> articles.size() == 1 && !articles.getFirst().get("thumbnails").isNull()).getFirst();
        var thumbnails = article.get("thumbnails");

        assertThat(thumbnails.propertyNames()).containsExactlyInAnyOrder("small", "medium", "large");
        var large = thumbnails.get("large").asString();
        assertThat(large).startsWith(Infra.edge());
        var image = ImageIO.read(new ByteArrayInputStream(fetch(large)));
        assertThat(image.getWidth()).isEqualTo(600);
        assertThat(image.getHeight()).isEqualTo(400);
    }

    private static byte[] fetch(String url) {
        return RestClient.create().get().uri(URI.create(url)).retrieve().body(byte[].class);
    }
}
