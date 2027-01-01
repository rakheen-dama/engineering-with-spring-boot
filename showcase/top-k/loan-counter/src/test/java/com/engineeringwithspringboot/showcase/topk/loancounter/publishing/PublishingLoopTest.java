package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.OutageLog;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Settings;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** It goes on whatever comes of a round, and says what is wrong: once when it begins, once when it is over. */
@ExtendWith(OutputCaptureExtension.class)
class PublishingLoopTest {

    private static final Duration LONG = Duration.ofMinutes(5);
    private static final String AGAIN = "publishing again";
    private static final String WAITS = "counting and publishing wait: Kafka isn't answering (IllegalStateException: Kafka is away)";
    private static final String GOES_ON = "counting and publishing go on";

    private final Rounds rounds = new Rounds();
    private PublishingLoop loop;

    /** A publisher that does what the test says. */
    private static final class Rounds extends Publisher {

        private interface Round {
            boolean publish();
        }

        final AtomicInteger begun = new AtomicInteger();
        final AtomicInteger forgotten = new AtomicInteger();
        volatile Round now = () -> true;
        volatile Runnable forgetting = () -> { };

        Rounds() {
            super(null, null, null, null, null, new NetworkTime(Settings.of(List.of("jdbc:none")).properties().timeZone()),
                    new TestClock("2026-12-30T14:07:42.500Z"), Settings.of(List.of("jdbc:none")).properties());
        }

        @Override
        boolean publish() {
            begun.incrementAndGet();
            return now.publish();
        }

        @Override
        void forget() {
            forgotten.incrementAndGet();
            forgetting.run();
        }
    }

    private void start(Duration patience) {
        loop = new PublishingLoop(rounds, Duration.ofMillis(5), patience, new OutageLog(() -> Map.of("Kafka", new IllegalStateException("Kafka is away"))), new SimpleMeterRegistry());
        loop.start();
    }

    @AfterEach
    void stop() {
        loop.stop();
        assertThat(loop.isRunning()).isFalse();
    }

    /** From now on; returns when so many rounds of it are over. */
    private void rounds(int number, Rounds.Round round) {
        rounds.now = round;
        int until = rounds.begun.get() + number + 1;           // the one under way may be of the kind before
        await("so many rounds").atMost(Duration.ofSeconds(10)).until(() -> rounds.begun.get() > until);
    }

    private static long lines(CapturedOutput output, String text) {
        return output.getAll().lines().filter(line -> line.contains(text)).count();
    }

    @Test
    void anErrorIsNotTheEnd(CapturedOutput output) {
        start(LONG);
        rounds(2, () -> true);
        assertThat(rounds.forgotten).hasValue(0);
        rounds(3, () -> {
            throw new InternalError("planned");
        });
        assertThat(rounds.forgotten.get()).as("each time").isGreaterThanOrEqualTo(3);
        assertThat(lines(output, "a publication ended with an error")).isEqualTo(1);
        assertThat(lines(output, AGAIN)).isZero();
        rounds(2, () -> true);
        assertThat(lines(output, AGAIN)).isEqualTo(1);
        rounds(1, () -> {
            throw new StackOverflowError("another one");
        });
        assertThat(lines(output, "a publication ended with an error")).as("a new one, after a good round").isEqualTo(2);
    }

    /** Memory is short also for clearing up. */
    @Test
    void norIsOneWhileItForgets(CapturedOutput output) {
        var failing = new AtomicInteger(3);
        rounds.forgetting = () -> {
            if (failing.getAndDecrement() > 0) {
                throw new InternalError("planned, too");
            }
        };
        start(LONG);
        rounds.now = () -> {
            rounds.now = () -> {
                assertThat(rounds.forgotten).as("not before it has forgotten").hasValue(4);
                return true;
            };
            throw new InternalError("planned");
        };
        await("the next good one").atMost(Duration.ofSeconds(10)).until(() -> lines(output, AGAIN) == 1);
        assertThat(lines(output, "a publication ended with an error")).isEqualTo(1);
    }

    @Test
    void nothingToPublishForLongerThanAStart(CapturedOutput output) {
        start(Duration.ofMillis(100));
        rounds(1, () -> {
            throw new Publisher.NotNow("partition 2 has no mark");
        });
        await("a line").atMost(Duration.ofSeconds(10)).until(() -> lines(output, "partition 2 has no mark") == 1);
        rounds(10, rounds.now);
        assertThat(lines(output, "partition 2 has no mark")).isEqualTo(1);
        assertThat(lines(output, AGAIN)).isZero();
        rounds(2, () -> true);
        assertThat(lines(output, AGAIN)).isEqualTo(1);
    }

    /** At a start that is as it should be; and while another instance publishes, there is nothing to say at all. */
    @Test
    void notASecondTooEarly(CapturedOutput output) {
        start(LONG);
        rounds(10, () -> {
            throw new Publisher.NotNow("partition 2 has no mark");
        });
        rounds(2, () -> true);
        loop.stop();
        start(Duration.ZERO);
        rounds(10, () -> false);
        assertThat(lines(output, "partition 2 has no mark") + lines(output, AGAIN) + lines(output, "OutageLog")).isZero();
    }

    /** Only a publication shows that everything it needs is there. */
    @Test
    void nothingToPublishIsNoAnswer(CapturedOutput output) {
        start(LONG);
        rounds(2, () -> {
            throw new IllegalStateException("Kafka is away");
        });
        await("a line").atMost(Duration.ofSeconds(10)).until(() -> lines(output, WAITS) == 1);
        rounds(2, () -> {
            throw new Publisher.NotNow("partition 2 has no mark");
        });
        rounds(2, () -> false);
        assertThat(lines(output, GOES_ON)).isZero();
        rounds(2, () -> true);
        await("a line").atMost(Duration.ofSeconds(10)).until(() -> lines(output, GOES_ON) == 1);
        rounds(2, () -> true);
        assertThat(lines(output, "OutageLog")).as("one each").isEqualTo(2);
    }
}
