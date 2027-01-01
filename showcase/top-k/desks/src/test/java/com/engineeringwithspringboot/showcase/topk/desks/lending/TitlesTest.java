package com.engineeringwithspringboot.showcase.topk.desks.lending;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TitlesTest {

    @Test
    void theNetworksOwn() throws IOException {
        var titles = new Titles(Files.readAllLines(Path.of("../contracts/data/opening.csv")));

        assertThat(titles.opening()).hasSize(600).containsEntry("hw-0001", 170L);
        assertThat(titles.opening().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(278_673);
        assertThat(List.copyOf(titles.opening().keySet())).isSorted();
    }

    /** One of 6, 3 of 6 and 2 of 6: and nothing else. */
    @Test
    void whatIsPopularIsLentMoreOften() {
        var titles = new Titles(List.of("titleId,loans", "a,1", "b,3", "c,2"));
        var random = new Random(7);
        var lent = new HashMap<String, Integer>();
        for (int i = 0; i < 60_000; i++) {
            lent.merge(titles.any(random), 1, Integer::sum);
        }

        assertThat(lent).containsOnlyKeys("a", "b", "c");
        assertThat(lent.get("a")).isBetween(9_500, 10_500);
        assertThat(lent.get("b")).isBetween(29_500, 30_500);
        assertThat(lent.get("c")).isBetween(19_500, 20_500);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "titleId,loans", "a,1|b,2", "titleId,loans|a,0", "titleId,loans|a,-1", "titleId,loans|a", "titleId,loans|a,1|a,2",
            "titleId,loans|.a,1", "titleId,loans|a b,1", "titleId,loans|\"a\",1", "titleId,loans|a,1|"})
    void notAFileOfTitles(String file) {
        assertThatThrownBy(() -> new Titles(List.of(file.split("\\|", -1)))).isInstanceOf(IllegalStateException.class).hasMessageContaining("OPENING_FIGURES");
    }
}
