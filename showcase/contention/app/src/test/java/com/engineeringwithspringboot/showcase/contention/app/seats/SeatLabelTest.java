package com.engineeringwithspringboot.showcase.contention.app.seats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class SeatLabelTest {

    @Test
    void readsAndWritesLabels() {
        assertThat(SeatLabel.parse("AB12")).isEqualTo(new SeatLabel("AB", 12)).hasToString("AB12");
        assertThat(List.of(1, 26, 27, 50)).map(SeatLabel::rowLabel).containsExactly("A", "Z", "AA", "AX");
        for (var bad : List.of("", "a1", "A", "12", "ABC1", "A1234", "A1 ")) {
            assertThatThrownBy(() -> SeatLabel.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void adjacentSeatsAreInOneRowWithoutAGap() {
        var open = List.of(seat(1, "A", 1), seat(1, "A", 3), seat(1, "A", 4), seat(2, "B", 5), seat(2, "B", 6), seat(2, "B", 7));

        assertThat(AdjacentSeats.findFirst(open, 1)).extracting(Seat::label).containsExactly("A1");
        assertThat(AdjacentSeats.findFirst(open, 2)).extracting(Seat::label).containsExactly("A3", "A4");
        assertThat(AdjacentSeats.findFirst(open, 3)).extracting(Seat::label).containsExactly("B5", "B6", "B7");
        assertThat(AdjacentSeats.findFirst(open, 4)).isEmpty();
    }

    private static Seat seat(int index, String row, int number) {
        return new Seat(index * 100L + number, index, row, number, true);
    }
}
