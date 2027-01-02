package com.engineeringwithspringboot.showcase.instagram.feed.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ParallelTest {

    @Test
    void theResultsAreInTheOrderOfTheInputs() {
        var inputs = IntStream.range(0, 100).boxed().toList();
        assertThat(Parallel.map(inputs, 8, i -> i * 2)).isEqualTo(inputs.stream().map(i -> i * 2).toList());
    }

    /** One that is swallowed would pass for written entries, and the message would be deleted. */
    @Test
    void whateverGoesWrongIsThrown() {
        assertThatThrownBy(() -> Parallel.map(List.of(1, 2, 3), 2, i -> {
            throw new Away("somebody");
        })).isInstanceOf(Away.class);
        assertThatThrownBy(() -> Parallel.map(List.of(1, 2, 3), 2, i -> {
            throw new NoClassDefFoundError("test");
        })).isInstanceOf(NoClassDefFoundError.class);
    }
}
