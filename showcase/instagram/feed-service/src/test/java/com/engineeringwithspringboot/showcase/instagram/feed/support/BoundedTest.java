package com.engineeringwithspringboot.showcase.instagram.feed.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.instagram.feed.support.Bounded.TooLong;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class BoundedTest {

    @Test
    void whatIsDoneInTimeIsTheAnswer() {
        assertThat(Bounded.within(Duration.ofSeconds(10), () -> 7)).isEqualTo(7);
        assertThatThrownBy(() -> Bounded.within(Duration.ofSeconds(10), () -> {
            throw new Away("somebody");
        })).isInstanceOf(Away.class).hasMessage("somebody didn't answer");
    }

    /** A second try mustn't begin while the first is still at it. */
    @Test
    void whatTakesTooLongIsInterruptedAndAwaited() {
        var ended = new AtomicBoolean();
        var never = new CountDownLatch(1);
        assertThatThrownBy(() -> Bounded.within(Duration.ofMillis(50), Duration.ofSeconds(10), () -> {
            try {
                return never.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                ended.set(true);
                return false;
            }
        })).isInstanceOf(TooLong.class);
        assertThat(ended).isTrue();
    }
}
