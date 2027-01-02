package com.engineeringwithspringboot.showcase.instagram.processing.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class TransfersTest {

    @Test
    void aLargeFileMayTakeLonger() {
        assertThat(Transfers.time(0)).isEqualTo(Duration.ofMinutes(2));
        assertThat(Transfers.time(500_000_000)).isEqualTo(Duration.ofMinutes(2));
        assertThat(Transfers.time(5_000_000_000L)).as("at 5 MB/s").isEqualTo(Duration.ofSeconds(1000));
    }
}
