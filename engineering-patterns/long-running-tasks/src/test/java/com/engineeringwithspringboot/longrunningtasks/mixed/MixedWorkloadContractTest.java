package com.engineeringwithspringboot.longrunningtasks.mixed;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.longrunningtasks.ExportContractSupport;
import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.Job;
import com.engineeringwithspringboot.longrunningtasks.export.JobView;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 7. Three 4-second exports arrive just before twenty 50 ms ones. Two of the long ones
 * are big (40 pages); the third is small (8 pages) but each page is slow, so its size lies.
 * Both setups have three workers. No short export may take more than 3 s, start to finish, and
 * the long ones must still finish.
 */
public abstract class MixedWorkloadContractTest extends ExportContractSupport {

    static final Duration SHORT_JOB_BOUND = Duration.ofSeconds(3);

    @Test
    void shortExports_doNotWaitBehindLongOnes() {
        long account = newAccount();
        var longJobs = new ArrayList<Long>();
        longJobs.add(submit(new ExportRequest(account, 40, 100)));
        longJobs.add(submit(new ExportRequest(account, 40, 100)));
        longJobs.add(submit(new ExportRequest(account, 8, 500))); // looks short, is not
        var shortJobs = new ArrayList<Long>();
        for (int i = 0; i < 20; i++) {
            shortJobs.add(submit(new ExportRequest(account, 1, 50)));
        }

        assertThat(settles(account, Duration.ofSeconds(60))).as("every job finished").isTrue();
        assertThat(longJobs).allSatisfy(id -> assertThat(status(id)).isEqualTo(Job.Status.COMPLETED));
        var waits = shortJobs.stream().map(id -> jobs.find(id).orElseThrow()).map(MixedWorkloadContractTest::took).toList();
        System.out.printf("[%s] short exports took up to %d ms%n", strategyKey(), max(waits).toMillis());
        assertThat(max(waits)).as("the longest a short export took, from request to result").isLessThanOrEqualTo(SHORT_JOB_BOUND);
    }

    private static Duration took(JobView job) {
        return Duration.between(job.createdAt(), job.completedAt());
    }

    private static Duration max(List<Duration> durations) {
        return durations.stream().max(Duration::compareTo).orElseThrow();
    }
}
