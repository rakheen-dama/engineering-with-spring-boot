package com.engineeringwithspringboot.jobscheduler.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Api;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Sent;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** A poll hands over five runs of a job for every minute at once, and SQS doesn't take them all. None may be skipped. */
class RecurringHandOverTest extends SimulatedTime {

    @Test
    void sqsRefusesThreeOfThem() {
        assertThatNoMinuteIsMissing("ada", job -> sent.forJob(job).refuse(3));
    }

    @Test
    void theWholeBatchFails() {
        assertThatNoMinuteIsMissing("bob", job -> sent.forJob(job).dieBeforeSending());
    }

    private void assertThatNoMinuteIsMissing(String user, Consumer<String> trouble) {
        tick();
        var job = api.cron(user, "send-email", "minutely", "* * * * *", "UTC");
        var first = Instant.ofEpochSecond((clock.instant().getEpochSecond() / 60 + 1) * 60);
        trouble.accept(job);                                                   // for the watcher's next poll
        pass(Duration.ofMinutes(15));

        assertThat(sent.of(job).stream().map(Sent.Message::due).distinct().sorted().limit(15))
                .containsExactlyElementsOf(IntStream.range(0, 15).mapToObj(m -> first.plusSeconds(60L * m)).toList());
        assertThat(api.runs(user)).extracting(Api.Run::status).doesNotContain("MISSED");
        assertThat(sent.of(job)).as("in time")
                .allSatisfy(m -> assertThat(m.late()).isLessThanOrEqualTo(Duration.ofSeconds(2)));
    }
}
