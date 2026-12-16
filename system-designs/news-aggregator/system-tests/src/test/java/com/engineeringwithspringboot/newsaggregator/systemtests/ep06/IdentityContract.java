package com.engineeringwithspringboot.newsaggregator.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.newsaggregator.systemtests.support.Newsroom.Draft;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Topics;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Episode 6: the same story, more than once. With push and polling both running (episode 5), every story from a
 * WebSub publisher is found twice, with links tagged per channel ({@code utm_source=websub}, {@code =rss}); and
 * publishers correct headlines after publishing. A reader must see each story once, with its latest headline.
 * Redelivered or replayed events must not change that either. {@code ingestion.identity}: per-discovery ❌ |
 * canonical.
 */
abstract class IdentityContract extends SystemTest {

    protected abstract String identity();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.INGESTION, "ingestion.identity", identity());
    }

    @Test
    void aStoryFoundByPushAndByPollIsOneArticle() {
        var region = newRegion();
        var publisher = pushingPublisher(region);
        var stats = newsroom.stats(publisher);

        newsroom.publish(publisher, Draft.titled("Found twice"));
        awaitBothChannels(publisher, stats);

        assertThat(titles(region)).as("the region's feed once both channels found the story")
                .containsExactly("Found twice");
    }

    @Test
    void aCorrectedHeadlineReplacesTheOldOne() {
        var region = newRegion();
        var publisher = pushingPublisher(region);
        var item = newsroom.publish(publisher, Draft.titled("Mayor resigns"));
        awaitFeed(region, Duration.ofSeconds(20), articles -> !articles.isEmpty());
        var stats = newsroom.stats(publisher);

        newsroom.correctTitle(publisher, item.get("guid").asString(), "Mayor stays");
        awaitBothChannels(publisher, stats);

        assertThat(titles(region)).as("the region's feed once both channels found the correction")
                .containsExactly("Mayor stays");
    }

    @Test
    void replayingTheArticlesTopicChangesNothing() {
        var region = newRegion();
        var publisher = pushingPublisher(region);
        var stats = newsroom.stats(publisher);
        var item = newsroom.publish(publisher, Draft.titled("First headline"));
        newsroom.publish(publisher, Draft.titled("Another story"));
        newsroom.correctTitle(publisher, item.get("guid").asString(), "Second headline");
        awaitBothChannels(publisher, stats);
        var before = titles(region);

        system.stop(Service.FEED);
        Topics.rewind(system.feedGroup(), system.topic("news.articles"));
        system.start(Service.FEED);
        await().atMost(Duration.ofSeconds(30))
                .until(() -> Topics.lag(system.feedGroup(), system.topic("news.articles")) == 0);

        assertThat(titles(region)).as("the feed after every article event was applied a second time")
                .containsExactlyElementsOf(before);
    }

    /** A WebSub publisher whose subscription is active: each story reaches ingestion by push and by poll. */
    private String pushingPublisher(String region) {
        var publisher = newPublisher(region, true, "pushy");
        await().atMost(Duration.ofSeconds(10)).until(() -> "ACTIVE".equals(
                ingestion.publisher(publisher).get("pushState").asString()));
        return publisher;
    }

    /**
     * Waits until the change was pushed and also fetched by a poll, then until everything ingestion-service
     * published has reached feed-service.
     */
    private void awaitBothChannels(String publisher, JsonNode before) {
        await().atMost(Duration.ofSeconds(10)).until(() -> {
            var now = newsroom.stats(publisher);
            return now.get("pushesSent").asLong() > before.get("pushesSent").asLong()
                    && fullDownloads(now) > fullDownloads(before);
        });
        await().atMost(Duration.ofSeconds(20))
                .until(() -> Topics.lag(system.feedGroup(), system.topic("news.articles")) == 0);
    }

    private static long fullDownloads(JsonNode stats) {
        return stats.get("feedRequests").asLong() - stats.get("notModified").asLong();
    }

    private List<String> titles(String region) {
        return api.scroll(region, 50).stream().map(a -> a.get("title").asString()).toList();
    }
}
