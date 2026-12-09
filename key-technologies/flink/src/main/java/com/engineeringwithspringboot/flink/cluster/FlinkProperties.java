package com.engineeringwithspringboot.flink.cluster;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The embedded Flink cluster and what its jobs connect to.
 *
 * @param kafkaBootstrap      where the jobs' Kafka sources and sinks connect
 * @param taskManagers        TaskManagers in the MiniCluster (the workers)
 * @param slotsPerTaskManager task slots each TaskManager offers
 * @param parallelism         default parallelism of a submitted job
 * @param webPort             REST API and dashboard port; 0 picks a free one (tests)
 * @param checkpointInterval  how often the JobManager starts a checkpoint; tests use 1h and trigger them by hand
 * @param stateDir            checkpoints and savepoints go here (stand-in for S3/HDFS)
 * @param window              size of the click-count windows
 */
@ConfigurationProperties("ewsb.flink")
public record FlinkProperties(
        String kafkaBootstrap,
        int taskManagers,
        int slotsPerTaskManager,
        int parallelism,
        int webPort,
        Duration checkpointInterval,
        Path stateDir,
        Duration window) {
}
