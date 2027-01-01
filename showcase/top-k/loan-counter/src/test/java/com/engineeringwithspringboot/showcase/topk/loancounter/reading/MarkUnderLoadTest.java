package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.Burst;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Counter;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Watch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Gap 2: at every moment, whatever was answered with 202 before the mark is counted; with transactions held open and aborted. */
class MarkUnderLoadTest {

    @Test
    void theMarkNeverClaimsTooMuch() throws Exception {
        var counter = new Counter(Kafka.shared());
        try (var app = counter.app(); var burst = new Burst(counter, 5); var watch = new Watch(counter)) {
            TimeUnit.SECONDS.sleep(15);                            // so long is loans come in, not a wait for something
            var desks = burst.end();
            counter.assertExact(desks);
            assertThat(watch.wrongs(desks)).isEmpty();
        }
    }
}
