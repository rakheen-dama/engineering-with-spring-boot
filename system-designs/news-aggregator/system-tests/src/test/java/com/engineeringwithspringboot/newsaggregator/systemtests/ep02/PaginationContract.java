package com.engineeringwithspringboot.newsaggregator.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.newsaggregator.systemtests.support.Api;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Newsroom.Draft;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemTest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Episode 2: infinite scroll. A reader scrolls a region's feed ten articles at a time and must see every article
 * that was there when they started exactly once: none twice, none skipped. Two things get in the way: articles
 * that share a publication second (RSS dates have one-second resolution, and a batch shares one), and new articles
 * landing at the top while the reader scrolls. {@code feed.pagination}: offset ❌ | timestamp ❌ | keyset.
 */
public abstract class PaginationContract extends SystemTest {

    private static final int PAGE = 10;

    @Test
    void articlesSharingASecondAcrossAPageBoundaryAreAllShown() {
        var region = newRegion();
        var publisher = newPublisher(region, false);
        // 30 articles a minute apart, except positions 8-12 (newest first): one batch, one pubDate. Page one ends
        // in the middle of it.
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var drafts = new ArrayList<Draft>();
        for (int i = 0; i < 30; i++) {
            int minutesAgo = i >= 8 && i <= 12 ? 8 : i;
            drafts.add(Draft.at("Story " + i, now.minus(Duration.ofMinutes(minutesAgo))));
        }
        newsroom.publish(publisher, drafts);
        var everything = awaitArticles(region, 30);

        var seen = scroll(region, null);

        assertThat(titles(seen)).as("every article once, in feed order").containsExactlyElementsOf(titles(everything));
    }

    @Test
    void articlesPublishedWhileScrollingDoNotRepeatOrHideOlderOnes() {
        var region = newRegion();
        var publisher = newPublisher(region, false);
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var drafts = new ArrayList<Draft>();
        for (int i = 0; i < 30; i++) {
            drafts.add(Draft.at("Story " + i, now.minus(Duration.ofMinutes(i + 10))));
        }
        newsroom.publish(publisher, drafts);
        var before = awaitArticles(region, 30);

        var firstPage = api.page(region, PAGE, null);
        var breaking = new ArrayList<Draft>();
        for (int i = 0; i < 7; i++) {
            breaking.add(Draft.at("Breaking " + i, now.minus(Duration.ofMinutes(i))));
        }
        newsroom.publish(publisher, breaking);
        awaitArticles(region, 37);
        var seen = new ArrayList<>(Api.articles(firstPage));
        seen.addAll(scroll(region, firstPage.get("next").asString()));

        assertThat(titles(seen)).as("no article twice").doesNotHaveDuplicates();
        assertThat(titles(seen)).as("every article that was there when the reader started")
                .containsAll(titles(before));
    }

    /** Pages from {@code cursor} to the end. */
    private List<JsonNode> scroll(String region, String cursor) {
        var seen = new ArrayList<JsonNode>();
        var next = cursor;
        do {
            var page = api.page(region, PAGE, next);
            seen.addAll(Api.articles(page));
            next = page.get("next").isNull() ? null : page.get("next").asString();
        } while (next != null && seen.size() < 200);
        return seen;
    }

    /** Waits until feed-service has {@code count} articles in the region; returns them, newest first. */
    private List<JsonNode> awaitArticles(String region, int count) {
        return await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
                .until(() -> api.firstPage(region, 100), articles -> articles.size() == count);
    }

    /** Titles are unique within a test, and read better than ids in a failure. */
    private static List<String> titles(List<JsonNode> articles) {
        return articles.stream().map(a -> a.get("title").asString()).toList();
    }
}
