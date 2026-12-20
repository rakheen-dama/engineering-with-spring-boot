package com.engineeringwithspringboot.newsfeed.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Episode 9: most accounts haven't been opened for weeks. Their feeds needn't be kept, but must be there on return. */
abstract class AbsentReaderContract extends SystemTest {

    /** feed.fanout-to */
    abstract String fanoutTo();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.fanout-to", fanoutTo());
    }

    @Test
    void nothingIsWrittenForSomebodyWhoIsAwayAndNothingIsMissingWhenTheyReturn() {
        activeReader("ada", "bob");
        post("bob", "long ago");
        eventually("ada's feed", () -> stored("ada").size(), 1);

        clock.advance(Duration.ofDays(31));
        IntStream.rangeClosed(1, 30).forEach(i -> post("bob", "b" + i));
        awaitWorkers();
        int copies = stored("ada").size() - 1;                     // "long ago" was copied while she was here
        System.out.printf("episode 9, %s: %d feed entries written while the reader was away%n", fanoutTo(), copies);

        assertThat(top("ada", 3)).as("on return").containsExactly("b30", "b29", "b28");
        post("bob", "b31");
        eventually("kept up to date again", () -> stored("ada").size() >= 31 ? top("ada", 2) : null, List.of("b31", "b30"));
        assertThat(api.scroll("ada", 10)).as("all of it").hasSize(32).doesNotHaveDuplicates().endsWith("long ago");
        assertThat(copies).as("entries written while away").isZero();
    }
}
