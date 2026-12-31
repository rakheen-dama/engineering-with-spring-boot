package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.toptitles.redis.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Together;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;

class PlacesTest {

    private final Places places = new Places(2);

    @Test
    void oneTooManyWaitsForASecondAtMost() throws Exception {
        var arrived = new CountDownLatch(2);
        var goOn = new CountDownLatch(1);
        var two = Together.start(2, _ -> places.take(_ -> {
            arrived.countDown();
            try {
                return goOn.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }));
        try {
            assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();
            isBusy(() -> places.take(_ -> "never"));
        } finally {
            goOn.countDown();
        }
        assertThat(Together.results(two)).containsOnly(true);
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> places.take(_ -> {
                throw new IllegalStateException("broken");
            })).hasMessage("broken");                                        // each gives its place back
        }
    }

    /** Redis is only to blame if it had all the time that it may take. */
    @Test
    void whoseFaultItIs() {
        assertThatThrownBy(() -> places.take(_ -> {
            throw new Redis.Away("gone");
        })).isInstanceOf(Redis.Away.class);
        isBusy(() -> places.take(deadline -> {
            assertThat(deadline.left()).isLessThan(Duration.ofMillis(1_800));
            while (!deadline.passed()) {
                LockSupport.parkNanos(deadline.left().toNanos());
            }
            throw new Redis.Away("no answer in time");
        }));
    }

    private static void isBusy(Runnable request) {
        assertThatThrownBy(request::run).isInstanceOfSatisfying(Refused.class, e -> assertThat(e.code()).isEqualTo(Refused.Code.BUSY));
    }
}
