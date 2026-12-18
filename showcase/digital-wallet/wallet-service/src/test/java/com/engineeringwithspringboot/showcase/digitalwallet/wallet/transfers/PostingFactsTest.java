package com.engineeringwithspringboot.showcase.digitalwallet.wallet.transfers;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PostingFactsTest {

    @ParameterizedTest
    @CsvSource({"PT-0.2S, less than a second", "PT0.4S, less than a second", "PT14.9S, 14 s", "PT3M, 3 min", "PT3H, 3 h", "P5D, 5 days"})
    void howLongAgoAKeyWasUsed(Duration time, String text) {
        assertThat(PostingFacts.ago(time)).isEqualTo(text);
    }
}
