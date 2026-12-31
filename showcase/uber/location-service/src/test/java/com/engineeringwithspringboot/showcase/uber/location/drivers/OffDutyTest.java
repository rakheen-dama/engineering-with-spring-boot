package com.engineeringwithspringboot.showcase.uber.location.drivers;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.location.regions.Shards;
import com.engineeringwithspringboot.showcase.uber.location.support.Ground;
import com.engineeringwithspringboot.showcase.uber.location.support.LocationTest;
import com.engineeringwithspringboot.showcase.uber.location.support.Together;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** 204 means that no search finds the driver any more, whatever is still under way. */
class OffDutyTest extends LocationTest {

    @Test
    void goneAtOnceAndNoLatePingBringsThemBack() {
        var here = somewhere();
        var dee = somebody("dee");
        var session = onDuty(dee, here);
        assertThat(offDuty(dee, session).status()).isEqualTo(204);
        assertThat(near(here)).isEmpty();
        assertThat(ping(dee, session, 2, here).status()).isEqualTo(204);
        assertThat(near(here)).isEmpty();
        assertThat(offDuty(dee, session).status()).as("said twice").isEqualTo(204);

        var next = onDuty(dee, here);
        assertThat(near(here)).as("on duty again at once").containsExactly(dee);
        assertThat(offDuty(dee, session).status()).as("the old session, once more").isEqualTo(204);
        assertThat(near(here)).containsExactly(dee);
        offDuty(dee, next);
        assertThat(near(here)).isEmpty();
    }

    @Test
    void whoWasNeverSeenCanGoToo() {
        var dee = somebody("dee");
        var session = session();
        assertThat(offDuty(dee, session).status()).isEqualTo(204);
        assertThat(redis().get(Shards.of(dee, 3)).commands().pttl("geo:driver:" + dee)).as("not kept for ever").isPositive();
        var here = somewhere();
        ping(dee, session, 1, here);
        assertThat(near(here)).as("its first ping comes after its end").isEmpty();
    }

    /** The ping that crosses a border, others that overtake it, and the end of the session, all at the same moment. */
    @Test
    void inTheMiddleOfPings() {
        for (int round = 0; round < 60; round++) {
            var here = somewhere();
            var there = Ground.from(here, 30_000, 0);
            var dee = somebody("dee");
            var session = onDuty(dee, here);
            clock.advance(Duration.ofMillis(5));
            var replies = Together.run(5, i -> i == 2 ? offDuty(dee, session) : ping(dee, session, i + 2, there));
            assertThat(replies).allSatisfy(reply -> assertThat(reply.status()).isEqualTo(204));
            assertThat(near(here)).as("round %d", round).isEmpty();
            assertThat(near(there)).as("round %d", round).isEmpty();
            assertThat(position(dee).body().required("position").isNull()).isTrue();
        }
    }

    /** Pings alone, overtaking each other: the newest wins. */
    @Test
    void theNewestOfManyPingsWins() {
        for (int round = 0; round < 40; round++) {
            var here = somewhere();
            var there = Ground.from(here, 30_000, 0);
            var middle = Ground.from(here, 15_000, 0);
            var dee = somebody("dee");
            var session = session();
            Together.run(6, i -> ping(dee, session, i + 1, i % 2 == 0 ? here : there));
            assertThat(position(dee).body().at("/position/lng").asDouble()).isEqualTo(there.lng());
            clock.advance(Duration.ofMillis(5));
            ping(dee, session, 7, there);
            assertThat(near(middle, 16_000, 10)).as("once, not twice").containsExactly(dee);
            assertThat(near(there)).as("round %d", round).containsExactly(dee);
        }
    }
}
