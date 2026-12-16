package com.engineeringwithspringboot.youtube.systemtests.ep04;

/**
 * The DAG: split, then one activity per (chunk, rung), all scheduled at once and taken by any worker with a free
 * slot, then package. Temporal records each finished transcode; a dead worker's in-flight ones are retried elsewhere.
 */
class DagTest extends PipelineContract {

    @Override
    protected String pipeline() {
        return "dag";
    }
}
