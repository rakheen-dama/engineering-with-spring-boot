package com.engineeringwithspringboot.newsaggregator.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsaggregator.systemtests.support.Newsroom.Draft;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Episode 7: thumbnails without slowing articles down. A thumbnail means fetching the publisher's image (from a
 * host that can be slow or down) and resizing it; an article must reach the feed within its freshness bound
 * whatever happens to its image or to media-service. Its thumbnails follow when they can, and the feed shows a
 * placeholder until then. {@code ingestion.thumbnails}: inline ❌ | async.
 */
abstract class ThumbnailContract extends SystemTest {

    protected abstract String thumbnails();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.INGESTION, "ingestion.thumbnails.option", thumbnails());
    }

    @Test
    void aSlowImageHostDelaysNoArticle() {
        var region = newRegion();
        // The hold ends well inside media-service's patience for one image (3 attempts of 2 s, pauses of 0.5 and 1 s:
        // about 7.5 s here), so its fetch then succeeds; a longer hold would make it give the image up for good.
        var slow = newPublisher(region, false, "a-slow-images");
        var other = newPublisher(region, false, "b-other");
        newsroom.holdImages(slow);
        try {
            newsroom.publish(slow, Draft.titled("Story with a slow image"));
            newsroom.publish(other, Draft.titled("Story next door"));

            assertThat(awaitTitles(region, Duration.ofSeconds(10), titles -> titles.size() == 2))
                    .as("the feed while one publisher's image host doesn't answer")
                    .containsExactlyInAnyOrder("Story with a slow image", "Story next door");
        } finally {
            newsroom.releaseImages(slow);
        }
        awaitFeed(region, Duration.ofSeconds(20), ThumbnailContract::allHaveThumbnails);
    }

    @Test
    void articlesKeepFlowingWhileMediaServiceIsDown() {
        var region = newRegion();
        var publisher = newPublisher(region, false, "publisher");
        system.stop(Service.MEDIA);
        try {
            newsroom.publish(publisher, Draft.titled("Published during the outage"));

            assertThat(awaitTitles(region, Duration.ofSeconds(10), titles -> titles.size() == 1))
                    .as("the feed while media-service is down").containsExactly("Published during the outage");
        } finally {
            system.start(Service.MEDIA);
        }
        awaitFeed(region, Duration.ofSeconds(30), ThumbnailContract::allHaveThumbnails);
    }

    private static boolean allHaveThumbnails(List<JsonNode> articles) {
        return !articles.isEmpty() && articles.stream().noneMatch(a -> a.get("thumbnails").isNull());
    }
}
