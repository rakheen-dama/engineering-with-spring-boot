package com.engineeringwithspringboot.longrunningtasks.liveness;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.longrunningtasks.ExportContractSupport;
import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.Job;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 3. The queue must tell a dead worker from a slow one. Tests run with a 1 s lease.
 */
public abstract class LivenessContractTest extends ExportContractSupport {

    /** The worker dies on page 3. Another worker must finish the job. */
    @Test
    void aJobWhoseWorkerDies_isFinishedByAnotherWorker() {
        long account = newAccount();
        failures.crashWhileRendering(account, 3, 1);

        long job = submit(new ExportRequest(account, 6, 50));

        awaitStatus(job, Job.Status.COMPLETED, Duration.ofSeconds(10));
        assertThat(attempts(job)).as("attempts: the one that died, then the one that finished").isEqualTo(2);
    }

    /** A healthy worker on a 3 s job, three times the lease. Nobody else may start it. */
    @Test
    void aLongJobOnALiveWorker_runsOnce() {
        long account = newAccount();

        long job = submit(new ExportRequest(account, 30, 100));

        awaitStatus(job, Job.Status.COMPLETED, Duration.ofSeconds(15));
        assertThat(attempts(job)).as("workers that started this job (its lease is 1 s, the job takes 3 s)").isEqualTo(1);
        assertThat(notifications(account)).as("'export ready' notifications").isEqualTo(1);
    }
}
