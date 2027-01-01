package com.engineeringwithspringboot.showcase.topk.desks.comparison;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.desks.comparison.Comparison.Differing;
import com.engineeringwithspringboot.showcase.topk.desks.comparison.Comparison.Window;
import com.engineeringwithspringboot.showcase.topk.desks.handingin.Dueslip.Board;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** contracts/stand-in.md, "Comparing the books", step 3. */
class TitleByTitleTest {

    private final Map<String, Long> before = new LinkedHashMap<>(Map.of("a", 100L));

    @Test
    void theSame() {
        assertThat(compare(Map.of("a", 5L), Map.of("a", 105L, "somebody-elses", 7L))).isEqualTo(new Window("ever", 1, 0, 105, 105, 0, List.of()));
    }

    /** One loan too few, one too many: even if the sums agree. */
    @Test
    void everyDifferenceShowsAlsoWhenTheSumsAgree() {
        before.put("b", 10L);
        assertThat(compare(Map.of("a", 5L, "b", 1L), Map.of("a", 104L, "b", 12L)))
                .isEqualTo(new Window("ever", 2, 0, 116, 116, 2, List.of(new Differing("a", 105, 104), new Differing("b", 11, 12))));
    }

    /** With fewer than 1,000 titles on it, the board says 0 of whatever it doesn't list. */
    @Test
    void whatAShortBoardDoesNotListIsZero() {
        before.put("a", 0L);
        assertThat(compare(Map.of("a", 5L), Map.of())).isEqualTo(new Window("ever", 1, 0, 5, 0, 1, List.of(new Differing("a", 5, 0))));
        assertThat(compare(Map.of(), Map.of())).isEqualTo(new Window("ever", 1, 0, 0, 0, 0, List.of()));
    }

    /** With 1,000 it says nothing about the others: neither equal nor different. */
    @Test
    void whatAFullBoardDoesNotListIsNotCompared() {
        before.put("b", 10L);
        var board = new HashMap<String, Long>();
        for (int i = 0; i < 999; i++) {
            board.put("other-" + i, 500L);
        }
        board.put("a", 105L);
        assertThat(compare(Map.of("a", 5L, "b", 1L), board)).isEqualTo(new Window("ever", 1, 1, 105, 105, 0, List.of()));
    }

    @Test
    void twentyAreShownAndAllAreCounted() {
        for (int i = 0; i < 30; i++) {
            before.put("t-%02d".formatted(i), 1L);
        }
        var window = compare(Map.of(), Map.of("a", 100L));
        assertThat(window.differ()).isEqualTo(30);
        assertThat(window.differing()).hasSize(20).first().isEqualTo(new Differing("t-00", 1, 0));
    }

    private Window compare(Map<String, Long> handedIn, Map<String, Long> board) {
        return TitleByTitle.compare("ever", before, handedIn, new Board(null, null, Instant.EPOCH, board));
    }
}
