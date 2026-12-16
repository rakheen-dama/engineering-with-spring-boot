package com.engineeringwithspringboot.paymentsystem.vault;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The vault refuses mistyped numbers before anything reaches the network (the Luhn check digit). */
class LuhnTest {

    @Test
    void acceptsTheTestCards() {
        assertThat(Cards.luhn("4242424242424242")).isTrue();
        assertThat(Cards.luhn("4000000000000002")).isTrue();
        assertThat(Cards.luhn("4000000000009995")).isTrue();
    }

    @Test
    void refusesAMistypedNumber() {
        assertThat(Cards.luhn("4242424242424241")).isFalse();
        assertThat(Cards.luhn("4242424242424224")).isFalse();
    }
}
