package com.engineeringwithspringboot.flink.cluster;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.apache.flink.api.common.JobID;
import org.apache.flink.api.common.JobStatus;
import org.apache.flink.configuration.CheckpointingOptions;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.configuration.MetricOptions;
import org.apache.flink.configuration.RestOptions;
import org.apache.flink.configuration.RestartStrategyOptions;
import org.apache.flink.configuration.StateBackendOptions;
import org.apache.flink.configuration.WebOptions;
import org.apache.flink.core.execution.CheckpointType;
import org.apache.flink.core.execution.SavepointFormatType;
import org.apache.flink.runtime.execution.ExecutionState;
import org.apache.flink.runtime.jobgraph.SavepointRestoreSettings;
import org.apache.flink.runtime.minicluster.MiniCluster;
import org.apache.flink.runtime.minicluster.MiniClusterConfiguration;
import org.apache.flink.state.rocksdb.RocksDBNativeMetricOptions;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * A real Flink cluster inside the app's JVM: one JobManager and {@code taskManagers} TaskManagers.
 * Jobs are dataflow graphs built with the DataStream API and submitted to it, as {@code flink run} would.
 */
@Component
public class FlinkCluster implements DisposableBean {

    private final FlinkProperties properties;
    private final MiniCluster cluster;
    /** MiniCluster addresses TaskManagers by index and never reuses one, so remember which are alive. */
    private final List<Integer> liveTaskManagers = new ArrayList<>();
    private int taskManagersStarted;

    public FlinkCluster(FlinkProperties properties) throws Exception {
        this.properties = properties;
        this.cluster = new MiniCluster(new MiniClusterConfiguration.Builder()
                .setConfiguration(configuration(properties))
                .setNumTaskManagers(properties.taskManagers())
                .setNumSlotsPerTaskManager(properties.slotsPerTaskManager())
                .build());
        cluster.start();
        for (; taskManagersStarted < properties.taskManagers(); taskManagersStarted++) {
            liveTaskManagers.add(taskManagersStarted);
        }
    }

    private static Configuration configuration(FlinkProperties properties) {
        var state = properties.stateDir().toAbsolutePath();
        var conf = new Configuration();
        // State lives in RocksDB on each TaskManager; checkpoints copy only what changed (incremental).
        conf.set(StateBackendOptions.STATE_BACKEND, "rocksdb");
        conf.set(CheckpointingOptions.INCREMENTAL_CHECKPOINTS, true);
        conf.set(CheckpointingOptions.CHECKPOINT_STORAGE, "filesystem");
        conf.set(CheckpointingOptions.CHECKPOINTS_DIRECTORY, state.resolve("checkpoints").toUri().toString());
        conf.set(CheckpointingOptions.SAVEPOINT_DIRECTORY, state.resolve("savepoints").toUri().toString());
        // After a failure: restore the latest checkpoint and try again, for as long as it takes.
        conf.set(RestartStrategyOptions.RESTART_STRATEGY, "fixed-delay");
        conf.set(RestartStrategyOptions.RESTART_STRATEGY_FIXED_DELAY_ATTEMPTS, Integer.MAX_VALUE);
        conf.set(RestartStrategyOptions.RESTART_STRATEGY_FIXED_DELAY_DELAY, Duration.ofMillis(200));
        // The REST API has no authentication, and the dashboard can upload and run jars: keep it on
        // loopback and switch jar submission off. Jobs are submitted by the app, not through it.
        conf.set(RestOptions.BIND_ADDRESS, "127.0.0.1");
        conf.set(RestOptions.ADDRESS, "localhost");
        conf.set(RestOptions.BIND_PORT, String.valueOf(properties.webPort()));
        conf.set(WebOptions.SUBMIT_ENABLE, false);
        // The REST API caches metrics, checkpoint stats and the job graph; keep the caches short so
        // contracts see current numbers.
        conf.set(MetricOptions.METRIC_FETCHER_UPDATE_INTERVAL, Duration.ofMillis(200));
        conf.set(RestOptions.CACHE_CHECKPOINT_STATISTICS_TIMEOUT, Duration.ofMillis(100));
        conf.set(RestOptions.CACHE_EXECUTION_GRAPH_TIMEOUT, Duration.ofMillis(100));
        conf.set(RocksDBNativeMetricOptions.ESTIMATE_NUM_KEYS, true);
        return conf;
    }

    /** Builds the dataflow graph with {@code define} and submits it. */
    public JobID submit(String name, Consumer<StreamExecutionEnvironment> define) {
        return submit(name, properties.parallelism(), null, define);
    }

    /**
     * @param restoreFrom a savepoint path to start from, or {@code null} for empty state
     */
    public JobID submit(String name, int parallelism, String restoreFrom, Consumer<StreamExecutionEnvironment> define) {
        var jobConf = new Configuration();
        jobConf.set(CheckpointingOptions.CHECKPOINTING_INTERVAL, properties.checkpointInterval());
        // Flink schedules the first checkpoint at a random point between the minimum pause and the
        // interval, and restarts its scheduler after the minimum pause. With the pause equal to the
        // interval, "every hour" (the tests' setting) means no checkpoint unless one is asked for.
        jobConf.set(CheckpointingOptions.MIN_PAUSE_BETWEEN_CHECKPOINTS, properties.checkpointInterval());
        var env = StreamExecutionEnvironment.getExecutionEnvironment(jobConf);
        env.setParallelism(parallelism);
        define.accept(env);
        var graph = env.getStreamGraph();
        graph.setJobName(name);
        graph.setJobId(new JobID());
        if (restoreFrom != null) graph.setSavepointRestoreSettings(SavepointRestoreSettings.forPath(restoreFrom));
        var jobId = join(cluster.submitJob(graph)).getJobID();
        try {
            awaitAllTasksRunning(jobId);
        } catch (RuntimeException neverRan) {
            cancel(jobId);   // don't leave it restarting forever, holding slots
            throw neverRan;
        }
        return jobId;
    }

    /** Asks the JobManager for a checkpoint now and waits until every operator has acknowledged it. */
    public long checkpoint(JobID job) {
        return join(cluster.triggerCheckpoint(job, CheckpointType.CONFIGURED));
    }

    /** Takes a savepoint and stops the job: the planned way to upgrade or rescale it. */
    public String stopWithSavepoint(JobID job) {
        var dir = properties.stateDir().toAbsolutePath().resolve("savepoints").toUri().toString();
        return join(cluster.stopWithSavepoint(job, dir, false, SavepointFormatType.CANONICAL));
    }

    /**
     * Every TaskManager dies at once (think: the machines are gone), then the same number of new, empty
     * ones join. Whatever lived only in a TaskManager's memory is lost; the JobManager restarts the job
     * from its latest completed checkpoint.
     */
    public synchronized void crashTaskManagers() throws Exception {
        for (int index : liveTaskManagers) join(cluster.terminateTaskManager(index));
        liveTaskManagers.clear();
        for (int i = 0; i < properties.taskManagers(); i++) {
            cluster.startTaskManager();
            liveTaskManagers.add(taskManagersStarted++);
        }
    }

    public JobStatus status(JobID job) {
        return join(cluster.getJobStatus(job));
    }

    public void cancel(JobID job) {
        if (!status(job).isGloballyTerminalState()) join(cluster.cancelJob(job));
        awaitTerminal(job);
    }

    public void cancelAll() {
        for (var job : join(cluster.listJobs())) {
            if (!job.getJobState().isGloballyTerminalState()) cancel(job.getJobId());
        }
    }

    /** Base address of Flink's REST API (and dashboard). */
    public java.net.URI restAddress() {
        return join(cluster.getRestAddress());
    }

    /** Waits until every subtask of the job is RUNNING: checkpoints are refused before that. */
    public void awaitAllTasksRunning(JobID job) {
        await(job, () -> {
            var graph = join(cluster.getArchivedExecutionGraph(job));
            if (graph.getState().isGloballyTerminalState()) {
                throw new IllegalStateException("job " + job + " ended: " + graph.getState()
                        + " " + graph.getFailureInfo());
            }
            for (var vertex : graph.getAllExecutionVertices()) {
                if (vertex.getExecutionState() != ExecutionState.RUNNING) return false;
            }
            return true;
        });
    }

    private void awaitTerminal(JobID job) {
        await(job, () -> status(job).isGloballyTerminalState());
    }

    private static void await(JobID job, java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new IllegalStateException("timed out waiting for job " + job);
            try {
                Thread.sleep(50);   // polling the JobManager, not widening a race
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    private static <T> T join(java.util.concurrent.CompletableFuture<T> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    @Override
    public void destroy() throws Exception {
        cluster.close();
    }
}
