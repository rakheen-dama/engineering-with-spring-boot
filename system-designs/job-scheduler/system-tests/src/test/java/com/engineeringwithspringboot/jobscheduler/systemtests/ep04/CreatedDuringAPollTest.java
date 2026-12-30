package com.engineeringwithspringboot.jobscheduler.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** Two of them hand runs over now, the watcher and whoever creates a job. They mustn't both send the same one. */
class CreatedDuringAPollTest extends SimulatedTime {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.poll-every", "10s");
    }

    @Test
    void aPollLeavesARunAloneThatIsJustBeingSent() {
        tick();
        clock.advance(Duration.ofSeconds(10));
        var once = new AtomicBoolean();
        sent.beforeSending(() -> {
            if (once.compareAndSet(false, true)) {
                tick();                                     // the run is written down, and not sent yet
            }
        });
        var everyMinute = api.cron("ada", "send-email", "job", "* * * * *", "UTC");
        assertThat(once).isTrue();
        assertThat(sent.of(everyMinute)).extracting(m -> m.due()).isNotEmpty().doesNotHaveDuplicates();
    }

    /** It left it alone for a reason that may be gone: the one who was about to send it has died. */
    @Test
    void aLaterPollSendsItIfNobodyDid() {
        sent.dieBeforeSending();
        var job = api.now("bob", "send-email", "job");
        assertThat(sent.of(job)).isEmpty();
        pass(Duration.ofSeconds(30));
        assertThat(sent.of(job)).hasSize(1);
    }
}
