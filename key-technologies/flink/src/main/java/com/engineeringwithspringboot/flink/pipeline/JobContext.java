package com.engineeringwithspringboot.flink.pipeline;

import java.io.Serializable;
import java.time.Duration;

/**
 * What one run of a job reads and writes.
 *
 * @param runId          names the run; its rows in Postgres carry it, and it is the Kafka consumer group
 * @param topic          the clicks topic it reads
 * @param kafkaBootstrap where Kafka is
 * @param window         window size for the counts
 * @param database       where results go
 */
public record JobContext(String runId, String topic, String kafkaBootstrap, Duration window, Database database)
        implements Serializable {

    public JobContext withWindow(Duration size) {
        return new JobContext(runId, topic, kafkaBootstrap, size, database);
    }

    public String groupId() {
        return runId;
    }
}
