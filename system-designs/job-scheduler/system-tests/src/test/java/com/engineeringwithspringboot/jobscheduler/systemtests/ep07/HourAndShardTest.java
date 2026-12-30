package com.engineeringwithspringboot.jobscheduler.systemtests.ep07;

/** A hundred keys for each hour; the job's id says which. */
class HourAndShardTest extends RunKeyContract {

    @Override
    String runKey() {
        return "hour-and-shard";
    }
}
