package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Books;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Settings;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Vectors;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** contracts/counting.md, "Where to go on" (gap 8). */
class StartsTest {

    private final TestClock clock = new TestClock("2026-12-30T14:07:42.500Z");
    private Shards shards;
    private Shard shard;
    private Books books;
    private Starts starts;

    @BeforeEach
    void aNewShard() {
        shards = Databases.fresh(1, clock);
        shard = shards.of(0);
        books = new Books(shard);
        starts = new Starts(clock, Settings.of(List.of("jdbc:none")).properties());
    }

    @AfterEach
    void close() {
        shards.destroy();
    }

    private Position stored() {
        return Position.all(shard.db()).stream().findFirst().orElse(null);
    }

    static List<Arguments> starts() {
        return Vectors.cases("counting", "starts");
    }

    @ParameterizedTest
    @MethodSource("starts")
    void whereItGoesOn(JsonNode one) {
        var stored = one.required("stored");
        if (!stored.isNull()) {
            shard.db().sql("INSERT INTO positions (partition, topic_id, next_offset) VALUES (0, ?, ?)")
                    .params(stored.required("topicId").asString(), stored.required("position").asLong()).update();
        }
        var topic = one.required("topic");
        long goOnAt = starts.goOn(shard, 0, stored(), topic.required("topicId").asString(), topic.required("earliest").asLong(),
                topic.required("end").asLong());

        assertThat(goOnAt).isEqualTo(one.required("goOnAt").asLong());
        assertThat(stored()).isEqualTo(new Position(0, topic.required("topicId").asString(), goOnAt, null));
        var gap = one.required("gap");
        assertThat(books.rows("SELECT partition, reason, from_offset, to_offset FROM gaps")).isEqualTo(gap.isNull() ? List.of()
                : List.of("(0," + gap.required("reason").asString() + "," + gap.required("fromOffset").asLong() + ","
                        + (gap.required("toOffset").isNull() ? "" : gap.required("toOffset").asLong()) + ")"));
        if (!gap.isNull()) {
            assertThat(Missing.all(shard.db())).as("without a mark: from 1970")
                    .containsExactly(new Missing(Instant.EPOCH, Instant.parse("2026-12-30T14:08:42.500Z")));
        }
    }

    /** The missing loans came in after the mark, and may have been 7 days old then. */
    @Test
    void whenTheMissingOnesWereLent() {
        shard.db().sql("INSERT INTO positions VALUES (0, 'T1', 9, '2026-12-28T10:00:00Z')").update();
        starts.goOn(shard, 0, stored(), "T1", 10, 40);
        assertThat(Missing.all(shard.db())).containsExactly(
                new Missing(Instant.parse("2026-12-21T09:55:00Z"), Instant.parse("2026-12-30T14:08:42.500Z")));
        assertThat(books.mark(0)).as("the mark stays").isEqualTo(Instant.parse("2026-12-28T10:00:00Z"));
    }

    /** Somebody else was faster, or a frozen instance is still at it: nothing is moved, nothing noted. */
    @Test
    void onlyFromWhatWasRead() {
        var nothing = stored();
        starts.goOn(shard, 0, nothing, "T1", 0, 40);
        assertThatThrownBy(() -> starts.goOn(shard, 0, nothing, "T1", 12, 40)).isInstanceOf(PositionMoved.class);
        var before = stored();
        shard.db().sql("UPDATE positions SET next_offset = 50").update();
        assertThatThrownBy(() -> starts.goOn(shard, 0, before, "T2", 0, 7)).isInstanceOf(PositionMoved.class);
        assertThat(books.position(0)).isEqualTo(50);
        assertThat(books.number("SELECT count(*) FROM gaps")).isZero();
    }
}
