package com.engineeringwithspringboot.newsaggregator.ingestion.poll;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** WebSub discovery from HTTP Link headers (RFC 8288), as publishers send them. */
class LinkHeaderTest {

    private static final String FEED = "https://news.example.com/feeds/rss";

    @Test
    void readsHubAndSelfFromOneHeaderOrSeveral() {
        var oneHeader = "<https://hub.example.com/>; rel=\"hub\", <" + FEED + ">; rel=self";
        assertThat(LinkHeader.parse(List.of(oneHeader), FEED))
                .isEqualTo(new LinkHeader("https://hub.example.com/", FEED));
        assertThat(LinkHeader.parse(List.of("<https://hub.example.com/>; rel=hub", "<" + FEED + ">; rel=\"self\""), FEED))
                .isEqualTo(new LinkHeader("https://hub.example.com/", FEED));
    }

    @Test
    void quotedParametersMayHoldCommasAndSemicolons() {
        var header = "<https://hub.example.com/>; title=\"News, updates; more\"; rel=hub, <" + FEED + ">; rel=self";
        assertThat(LinkHeader.parse(List.of(header), FEED)).isEqualTo(new LinkHeader("https://hub.example.com/", FEED));
    }

    @Test
    void oneLinkMayCarrySeveralRelations() {
        assertThat(LinkHeader.parse(List.of("<https://hub.example.com/>; rel=\"hub alternate\""), FEED).hub())
                .isEqualTo("https://hub.example.com/");
    }

    @Test
    void relativeTargetsAreResolvedAgainstTheFeed() {
        assertThat(LinkHeader.parse(List.of("</hub>; rel=hub, <rss>; rel=self"), FEED))
                .isEqualTo(new LinkHeader("https://news.example.com/hub", "https://news.example.com/feeds/rss"));
    }

    @Test
    void aTargetThatIsNotAUriIsIgnored() {
        assertThat(LinkHeader.parse(List.of("<http://bad host/>; rel=hub"), FEED))
                .isEqualTo(new LinkHeader(null, null));
    }
}
