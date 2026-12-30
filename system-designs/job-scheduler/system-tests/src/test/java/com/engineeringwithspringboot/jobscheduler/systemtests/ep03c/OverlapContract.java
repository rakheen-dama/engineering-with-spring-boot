package com.engineeringwithspringboot.jobscheduler.systemtests.ep03c;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.outside.World;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Api;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Deaths;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** Episode 3c: jobs for every two seconds whose user wants one run at a time. The runs take longer than that. */
abstract class OverlapContract extends SystemTest {

    private final Deaths workers = new Deaths();

    /** schedule.overlap */
    abstract String overlap();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.overlap", overlap()).bean(Service.WORKER, workers)
                .set(Service.WORKER, "worker.visibility-timeout", "3s").set(Service.WORKER, "worker.backoff", "1s,2s,3s");
    }

    @Test
    void aRunThatIsDueTooSoonIsSkipped() {
        var takes = Duration.ofSeconds(5);
        world().rule("build-report", new World.Rule(200, takes));
        everyTwoSeconds("ada", "build-report");
        within(Duration.ofSeconds(25), "three reports", () -> callsOf("ada").size() >= 3, true);

        var calls = callsOf("ada");
        for (int i = 1; i < calls.size(); i++) {
            assertThat(Duration.between(calls.get(i - 1).at(), calls.get(i).at())).as("from one start to the next")
                    .isGreaterThanOrEqualTo(takes);
        }
        assertThat(api.runs("ada")).extracting(Api.Run::status).contains("DONE", "SKIPPED");
    }

    /** Four attempts with pauses of 1, 2 and 3 s: in the pauses the run isn't over. */
    @Test
    void aRunIsStillGoingBetweenItsAttempts() {
        world().rule("pay-out", new World.Rule(503, Duration.ZERO));
        everyTwoSeconds("bob", "pay-out");
        within(Duration.ofSeconds(25), "five calls", () -> callsOf("bob").size() >= 5, true);

        assertThat(callsOf("bob").subList(0, 4)).extracting(World.Call::key).as("the first run's four attempts")
                .containsOnly(callsOf("bob").getFirst().key());
    }

    @Test
    void aDeadWorkerDoesNotBlockTheJob() {
        var once = new AtomicBoolean();
        workers.beforeCalling((run, attempt) -> {
            if (run.userId().equals("cleo") && once.compareAndSet(false, true)) {
                throw new Deaths.Died();
            }
        });
        everyTwoSeconds("cleo", "send-email");
        within(Duration.ofSeconds(25), "two different runs done",
                () -> callsOf("cleo").stream().map(World.Call::key).distinct().count() >= 2, true);
    }

    private void everyTwoSeconds(String user, String task) {
        api.create(user, task, "job", Map.of("cron", "*/2 * * * * *", "overlap", "skip"));
    }

    private List<World.Call> callsOf(String user) {
        return world().calls().stream().filter(call -> call.userId().equals(user)).toList();
    }
}
