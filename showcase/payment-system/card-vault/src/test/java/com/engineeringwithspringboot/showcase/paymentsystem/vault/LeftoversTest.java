package com.engineeringwithspringboot.showcase.paymentsystem.vault;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.cards.Cards;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.TestCards;
import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Numbers nobody erased: their process died mid-charge, or the customer never paid. */
class LeftoversTest extends VaultTest {

    @Autowired
    Cards cards;

    /** Claimed as a charge claims it, and then nothing, as after a SIGKILL. */
    @Test
    void theNumberGoesAlthoughTheProcessThatUsedItDied() {
        var token = token(TestCards.fresh());
        var reference = reference();
        cards.claim(MERCHANT, token, reference);
        assertThat(row(token).hasNumber()).as("the charge is still running, as far as anyone knows").isTrue();

        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> !row(token).hasNumber());

        assertThat(row(token)).extracting(Row::used, Row::erased, Row::reference).containsExactly(true, true, reference);
    }

    @Test
    void aNumberNeverUsedGoesAfterFifteenMinutes() {
        var waiting = token(TestCards.fresh());
        var forgotten = token(TestCards.fresh());
        jdbc.sql("UPDATE cards SET created_at = now() - interval '14 minutes' WHERE token = ?").param(waiting).update();
        jdbc.sql("UPDATE cards SET created_at = now() - interval '15 minutes 1 second' WHERE token = ?").param(forgotten).update();

        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> !row(forgotten).hasNumber());

        assertThat(row(forgotten).used()).isFalse();
        assertThat(row(waiting).hasNumber()).isTrue();
    }

    @Test
    void rowsAreDeletedAfterTheirRetention() {
        var old = token(TestCards.fresh());
        var recent = token(TestCards.fresh());
        charge(old, reference());
        charge(recent, reference());
        jdbc.sql("UPDATE cards SET erased_at = now() - interval '91 days' WHERE token = ?").param(old).update();
        jdbc.sql("UPDATE cards SET erased_at = now() - interval '89 days' WHERE token = ?").param(recent).update();

        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> count(old) == 0);

        assertThat(count(recent)).isEqualTo(1);
    }

    private long count(String token) {
        return jdbc.sql("SELECT count(*) FROM cards WHERE token = ?").param(token).query(Long.class).single();
    }
}
