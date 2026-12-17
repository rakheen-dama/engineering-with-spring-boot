package com.engineeringwithspringboot.showcase.dashboard.actions;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class OutputTest {

    @Test
    void outputIsCappedAndSaysHowManyLinesWentFirst() {
        var output = new Output(1024);
        for (int i = 1; i <= 100; i++) {
            output.append("line %03d %s".formatted(i, "x".repeat(40)));
        }
        var snapshot = output.snapshot();
        var kept = snapshot.lines().stream().mapToInt(l -> l.text().length() + 1).skip(1).sum();

        assertThat(kept).isLessThanOrEqualTo(1024);
        assertThat(snapshot.dropped()).isGreaterThan(70);
        assertThat(snapshot.lines().getFirst().text()).startsWith("… " + snapshot.dropped() + " earlier lines dropped");
        assertThat(snapshot.lines().getLast().text()).startsWith("line 100");
    }

    @Test
    void aFollowerGetsTheLinesSoFarThenEveryNewOneThenTheEnd() {
        var output = new Output(1 << 20);
        output.append("one");
        var live = new ArrayList<String>();
        var ended = new boolean[1];
        var snapshot = output.follow(new Output.Listener() {
            @Override
            public void line(Output.Line line) {
                live.add(line.text());
            }

            @Override
            public void end() {
                ended[0] = true;
            }
        });
        output.append("two");
        output.end();
        output.append("after the end");

        assertThat(snapshot.lines()).extracting(Output.Line::text).containsExactly("one");
        assertThat(live).isEqualTo(List.of("two"));
        assertThat(ended[0]).isTrue();
        assertThat(output.snapshot().lines()).extracting(Output.Line::text).containsExactly("one", "two");
    }
}
