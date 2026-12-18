package com.engineeringwithspringboot.showcase.paymentsystem.vault.cards;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CardNumbersTest {

    @ParameterizedTest
    @CsvSource({"4242424242424242, visa", "5555555555554444, mastercard", "2223003122003222, mastercard",
            "378282246310005, amex", "6011111111111117, unknown", "3056930009020004, unknown"})
    void brandsAndCheckDigits(String number, String brand) {
        assertThat(CardNumbers.luhn(number)).isTrue();
        assertThat(CardNumbers.brand(number)).isEqualTo(brand);
        var mistyped = number.substring(0, 5) + (number.charAt(5) == '9' ? '0' : (char) (number.charAt(5) + 1))
                + number.substring(6);
        assertThat(CardNumbers.luhn(mistyped)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"4242424242424242", "4242 4242 4242 4242", "4242-4242-4242-4242", "378282246310005",
            "3782 822463 10005", "424242424242", "4242 4242 4242"})      // the vault takes 12 digits too
    void masksANumberWhereverItStands(String number) {
        assertThat(CardNumbers.mask(number)).isEqualTo("[card number]");
        assertThat(CardNumbers.mask("{\"n\":\"" + number + "\",\"x\":1}")).isEqualTo("{\"n\":\"[card number]\",\"x\":1}");
        assertThat(CardNumbers.mask("card" + number + ", 2030 " + number + " 123")).doesNotContain(number);
    }

    @Test
    void leavesEverythingElse() {
        for (var text : new String[] {"", "no digits", "4242424242424241", "424242424241", "42424242424", "1797580800 at 2026-12-18 08:30:00",
                "42424242424242424242424242424242", "traceId 4242424242424242a242424242424242 span a242424242424242",
                "tx_0123456789abcdefABCDEFgh"}) {
            assertThat(CardNumbers.mask(text)).isEqualTo(text);
        }
    }
}
