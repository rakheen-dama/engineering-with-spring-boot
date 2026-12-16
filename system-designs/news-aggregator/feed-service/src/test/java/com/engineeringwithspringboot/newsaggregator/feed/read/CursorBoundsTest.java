package com.engineeringwithspringboot.newsaggregator.feed.read;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.engineeringwithspringboot.newsaggregator.feed.article.ReadModel;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A cursor the reader made up is a 400 (BadRequest) before any query, never a 500 from Postgres. */
class CursorBoundsTest {

    private final ReadModel articles = mock(ReadModel.class);

    @ParameterizedTest
    @ValueSource(strings = {"page:0", "page:-3", "page:1000001", "page:9223372036854775807", "page:x", "next:2"})
    void offsetPagesRefuseBadPages(String cursor) {
        assertThatThrownBy(() -> new OffsetPages(articles, new FeedStats()).read("US", 20, cursor))
                .isInstanceOf(BadRequest.class);
        verifyNoInteractions(articles);
    }

    @ParameterizedTest
    @ValueSource(strings = {"before:9223372036854775807", "before:-9223372036854775808", "before:-62135596800001",
            "before:soon"})
    void timestampPagesRefuseTimesPostgresCannotHold(String cursor) {
        assertThatThrownBy(() -> new TimestampPages(articles, new FeedStats()).read("US", 20, cursor))
                .isInstanceOf(BadRequest.class);
        verifyNoInteractions(articles);
    }

    @ParameterizedTest
    @ValueSource(strings = {"garbage", "1765000000000|not-a-uuid", "17650|0b1e0b1e-0000-4000-8000-000000000000"})
    void keysetCursorsAreCheckedBeforeAnyRead(String cursor) {
        assertThatThrownBy(() -> new KeysetPages(articles, new FeedStats()).read("US", 20, cursor))
                .isInstanceOf(BadRequest.class);
        assertThatThrownBy(() -> new PrecomputedPages(null, articles, new FeedStats()).read("US", 20, cursor))
                .isInstanceOf(BadRequest.class);
        verifyNoInteractions(articles);
    }
}
