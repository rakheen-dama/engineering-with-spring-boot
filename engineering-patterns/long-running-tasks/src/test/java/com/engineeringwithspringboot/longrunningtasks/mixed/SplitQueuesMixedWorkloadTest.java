package com.engineeringwithspringboot.longrunningtasks.mixed;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.Job;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class SplitQueuesMixedWorkloadTest extends MixedWorkloadContractTest {

    @Override
    protected String strategyKey() {
        return "split-queues";
    }

    /** Routed to the fast queue by its size, stopped after 300 ms, finished on the slow queue. */
    @Test
    void aJobThatLiesAboutItsSize_isMovedToTheSlowQueue() {
        long job = submit(new ExportRequest(newAccount(), 8, 500));

        awaitStatus(job, Job.Status.COMPLETED, Duration.ofSeconds(15));
        var done = jobs.find(job).orElseThrow();
        assertThat(done.queue()).as("the queue that finished it").isEqualTo(SplitQueuesStrategy.SLOW);
        assertThat(done.attempts()).as("attempts (the cut-short run on the fast queue does not count)").isEqualTo(1);
    }
}
