package com.engineeringwithspringboot.flink.scaling;

import com.engineeringwithspringboot.flink.cluster.FlinkCluster;
import com.engineeringwithspringboot.flink.pipeline.Jobs;
import org.apache.flink.api.common.JobID;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 8: stop with a savepoint, then start the same graph from it with more parallelism. Keyed
 * state is stored in key groups (128 here, the default max parallelism); a new subtask takes over a
 * range of key groups, so each user's window state moves with their key. Operator uids match the
 * savepoint's state to the new job's operators.
 */
@Component("savepoint-rescale")
class SavepointRescale implements Rescaler {

    private final FlinkCluster cluster;
    private final Jobs jobs;

    SavepointRescale(FlinkCluster cluster, Jobs jobs) {
        this.cluster = cluster;
        this.jobs = jobs;
    }

    @Override
    public JobID rescale(JobID running, int parallelism) {
        var job = jobs.running(running);
        var savepoint = cluster.stopWithSavepoint(running);
        return jobs.start(job.job(), job.ctx(), parallelism, savepoint);
    }
}
