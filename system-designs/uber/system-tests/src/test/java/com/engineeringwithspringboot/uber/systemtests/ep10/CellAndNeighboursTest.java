package com.engineeringwithspringboot.uber.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** The regions that the circle touches, wherever they are kept. */
class CellAndNeighboursTest extends ShardingContract {

    @Override
    String sharding() {
        return "cell-and-neighbours";
    }

    /** 40 km in a straight line, a ping every 500 m: through several regions, never lost, never in two places. */
    @Test
    void aDriverWhoCrossesBordersIsInOnePlace() {
        var start = CENTRE.plus(200_000, 0);
        IntStream.rangeClosed(1, 80).forEach(i -> {
            var at = start.plus(0, 500 * i);
            ping("traveller", i, at);
            assertThat(near(at, 10)).containsExactly("traveller");
            assertThat(near(at.plus(0, -3_300), 10)).as("nobody was left behind at step " + i).isEmpty();
        });
    }
}
