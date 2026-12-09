package com.engineeringwithspringboot.flink.pipeline;

import com.engineeringwithspringboot.flink.cluster.FlinkCluster;
import com.engineeringwithspringboot.flink.cluster.FlinkProperties;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.flink.api.common.JobID;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.stereotype.Component;

/** Starts click jobs on the embedded cluster. */
@Component
public class Jobs {

    private final FlinkCluster cluster;
    private final FlinkProperties properties;
    private final Database database;
    private final Map<JobID, Running> running = new ConcurrentHashMap<>();

    /** What a submitted job was built from, so it can be submitted again (episode 8: rescaling). */
    public record Running(ClickJob job, JobContext ctx) {
    }

    public Jobs(FlinkCluster cluster, FlinkProperties properties, JdbcConnectionDetails jdbc) {
        this.cluster = cluster;
        this.properties = properties;
        this.database = new Database(jdbc.getJdbcUrl(), jdbc.getUsername(), jdbc.getPassword());
    }

    public JobContext context(String runId, String topic) {
        return new JobContext(runId, topic, properties.kafkaBootstrap(), properties.window(), database);
    }

    public JobID start(ClickJob job, JobContext ctx) {
        return remember(cluster.submit(ctx.runId(), env -> job.define(env, ctx)), job, ctx);
    }

    /** Same job graph, new parallelism; {@code savepoint} is the state to start from, or {@code null}. */
    public JobID start(ClickJob job, JobContext ctx, int parallelism, String savepoint) {
        return remember(cluster.submit(ctx.runId(), parallelism, savepoint, env -> job.define(env, ctx)), job, ctx);
    }

    /** Any other job over this context (episode 9's fraud detection). */
    public JobID start(String runId, java.util.function.Consumer<org.apache.flink.streaming.api.environment.StreamExecutionEnvironment> define) {
        return cluster.submit(runId, define);
    }

    public Running running(JobID jobId) {
        var job = running.get(jobId);
        if (job == null) throw new IllegalArgumentException("not started here: " + jobId);
        return job;
    }

    private JobID remember(JobID jobId, ClickJob job, JobContext ctx) {
        running.put(jobId, new Running(job, ctx));
        return jobId;
    }
}
