package com.engineeringwithspringboot.longrunningtasks.handoff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.longrunningtasks.ExportContractSupport;
import com.engineeringwithspringboot.longrunningtasks.demo.SimulatedCrash;
import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.Job;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 2. The web process dies after the job row commits and before the id reaches the
 * queue. The job is saved, so it must still run.
 */
public abstract class HandoffContractTest extends ExportContractSupport {

    @Test
    void aJobSavedButNeverQueued_stillRuns() {
        long account = newAccount();
        failures.crashAfterCommit(account);

        assertThatThrownBy(() -> strategy().submit(ExportRequest.of(account, 2), null))
                .isInstanceOf(SimulatedCrash.class);

        var saved = jobsOf(account);
        assertThat(saved).as("the job row committed before the crash").hasSize(1);
        awaitStatus(saved.getFirst().id(), Job.Status.COMPLETED, Duration.ofSeconds(10));
    }
}
