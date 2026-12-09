package com.engineeringwithspringboot.flink.scaling;

import com.engineeringwithspringboot.flink.cluster.FlinkCluster;
import com.engineeringwithspringboot.flink.pipeline.Jobs;
import org.apache.flink.api.common.JobID;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 8: cancel and submit again with more parallelism. The new job resumes from the offsets
 * Flink last committed to Kafka, but starts with empty state: whatever the open windows had counted
 * is gone. This is the "redistribute state by hand" problem from the start of the lesson, unsolved.
 */
@Component("restart-fresh")
class RestartFresh implements Rescaler {

    private final FlinkCluster cluster;
    private final Jobs jobs;

    RestartFresh(FlinkCluster cluster, Jobs jobs) {
        this.cluster = cluster;
        this.jobs = jobs;
    }

    @Override
    public JobID rescale(JobID running, int parallelism) {
        var job = jobs.running(running);
        cluster.cancel(running);
        return jobs.start(job.job(), job.ctx(), parallelism, null);
    }
}
