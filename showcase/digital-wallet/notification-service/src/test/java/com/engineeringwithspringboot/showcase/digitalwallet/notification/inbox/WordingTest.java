package com.engineeringwithspringboot.showcase.digitalwallet.notification.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.movements.Movement;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.movements.Movement.Kind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class WordingTest {

    /** Word for word the contract's table, which has a line for every kind. */
    @Test
    void itSaysWhatTheContractSays() throws Exception {
        var contract = Files.readString(Path.of("../contracts/events.md"));
        for (var kind : Kind.values()) {
            var line = Pattern.compile("^\\| `" + kind + "` \\| (.+) \\|$", Pattern.MULTILINE).matcher(contract);
            assertThat(line.find()).as(kind.name()).isTrue();
            assertThat(Wording.of(movement(kind, 1250, null)))
                    .isEqualTo(line.group(1).replace("{amount}", "12.50").replace("{payer's name}", "Ada"));
        }
        assertThat(Wording.of(movement(Kind.transfer, 5, "for the tea"))).isEqualTo("Ada paid you 0.05 · \"for the tea\"");
    }

    @Test
    void howLongItTook() {
        assertThat(Wording.took(Duration.ofMillis(-3))).isEqualTo("0 ms");
        assertThat(Wording.took(Duration.ofMillis(999))).isEqualTo("999 ms");
        assertThat(Wording.took(Duration.ofMillis(2450))).isEqualTo("2.4 s");
        assertThat(Wording.took(Duration.ofSeconds(90))).isEqualTo("1 min");
        assertThat(Wording.took(Duration.ofDays(1))).isEqualTo("24 h");
    }

    private static Movement movement(Kind kind, long amount, String note) {
        return new Movement("mv_x", kind, "usr_x", amount, "Ada", note, Instant.EPOCH);
    }
}
