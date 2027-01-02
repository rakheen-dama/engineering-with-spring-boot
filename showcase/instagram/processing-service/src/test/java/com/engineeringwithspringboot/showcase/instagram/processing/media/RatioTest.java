package com.engineeringwithspringboot.showcase.instagram.processing.media;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RatioTest {

    @Test
    void staysExact() {
        var film = Ratio.parse("24000/1001");
        assertThat(Ratio.of(96).by(film)).hasToString("1001/250");
        assertThat(Ratio.of(96).by(film).seconds()).isEqualTo("4.004000");
        assertThat(Ratio.parse("10.04")).hasToString("251/25");
        assertThat(Ratio.parse("25/1")).hasToString("25").isEqualTo(Ratio.of(25));
        assertThat(Ratio.of(1, 3).plus(Ratio.of(2, 3)).minus(Ratio.of(1))).isEqualTo(Ratio.ZERO);
    }

    @Test
    void roundsToTheNearestAndAHalfToTheEvenOne() {
        assertThat(Ratio.parse("2.4").round()).isEqualTo(2);
        assertThat(Ratio.parse("2.5").round()).isEqualTo(2);
        assertThat(Ratio.parse("3.5").round()).isEqualTo(4);
        assertThat(Ratio.parse("2.6").round()).isEqualTo(3);
        assertThat(Ratio.parse("-2.5").round()).isEqualTo(-2);
        assertThat(Ratio.parse("-2.6").round()).isEqualTo(-3);
    }
}
