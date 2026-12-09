package com.engineeringwithspringboot.flink.scaling;

import org.apache.flink.api.common.JobID;

/** Episode 8: moves a running job to a different parallelism (more TaskManager slots, more subtasks). */
public interface Rescaler {

    /** @return the id of the job that now runs at {@code parallelism} */
    JobID rescale(JobID running, int parallelism);
}
