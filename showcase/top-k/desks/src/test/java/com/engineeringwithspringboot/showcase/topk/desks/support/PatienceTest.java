package com.engineeringwithspringboot.showcase.topk.desks.support;

import static com.engineeringwithspringboot.showcase.topk.desks.support.Patience.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.desks.support.Patience.NotNow;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.Test;

/** The tests' waiting: a refusal that passes is waited out, anything else isn't. */
class PatienceTest {

    @Test
    void aPassingRefusalIsWaitedOut() {
        var asked = new AtomicInteger();
        await().until(() -> {
            if (asked.incrementAndGet() < 3) {
                throw new NotNow("503");
            }
            return true;
        });
        assertThat(asked).hasValue(3);
        assertThatThrownBy(() -> await().atMost(Duration.ofMillis(300)).until(() -> {
            throw new NotNow("503");
        })).isInstanceOf(ConditionTimeoutException.class);
        assertThatThrownBy(() -> await().until(() -> {
            throw new IllegalStateException("500");
        })).hasMessage("500");
    }

    /** As it happens: the books are away for a moment while a test waits for the desks. */
    @Test
    void theDesksStandingToo() throws InterruptedException {
        var database = Postgres.fresh();
        try (var dueslip = new FakeDueslip(Map.of()); var app = App.on(database, dueslip)) {
            await().until(() -> app.standing().get("ready").asBoolean());
            Postgres.close(database);
            assertThatThrownBy(app::standing).isInstanceOf(NotNow.class);
            var opening = Thread.ofVirtual().start(() -> {
                pause();
                Postgres.open(database);
            });
            await().until(() -> app.standing().get("ready").asBoolean());
            opening.join();
        }
    }

    private static void pause() {
        try {
            Thread.sleep(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
