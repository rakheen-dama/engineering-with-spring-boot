package com.engineeringwithspringboot.showcase.dashboard.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.dashboard.actions.Output;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class StreamControllerTest {

    /** A browser that stopped reading: the send never returns until the test lets it. */
    private static final class StuckEmitter extends SseEmitter {
        final CountDownLatch sending = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch completed = new CountDownLatch(1);

        StuckEmitter() {
            super(0L);
        }

        @Override
        public void send(SseEventBuilder builder) {
            sending.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void complete() {
            completed.countDown();
        }
    }

    @Test
    void aViewerStuckInAWriteIsUnsubscribedWhenItsQueueOverflows() throws Exception {
        var output = new Output(1024 * 1024);
        var emitter = new StuckEmitter();
        output.append("first");
        StreamController.follow("1", output, () -> null, emitter);
        assertThat(emitter.sending.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(output.followers()).isEqualTo(1);

        for (int i = 0; i <= StreamController.QUEUE_CAP; i++) {
            output.append("line " + i);
        }

        assertThat(output.followers()).as("while the write is still stuck").isZero();
        assertThat(emitter.completed.getCount()).isEqualTo(1);
        emitter.release.countDown();
        assertThat(emitter.completed.await(10, TimeUnit.SECONDS)).isTrue();
    }
}
