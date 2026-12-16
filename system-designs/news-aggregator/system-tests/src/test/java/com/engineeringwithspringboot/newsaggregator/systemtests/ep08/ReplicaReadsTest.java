package com.engineeringwithspringboot.newsaggregator.systemtests.ep08;

/** ✅ Writes to the primary, reads to any replica: reads spread, and go on while the primary is down. */
class ReplicaReadsTest extends RedisReadsContract {

    @Override
    protected String reads() {
        return "replicas";
    }
}
