package com.engineeringwithspringboot.flink.web;

import static com.engineeringwithspringboot.flink.web.Strategies.pick;

import com.engineeringwithspringboot.flink.clicks.ClickProducer;
import com.engineeringwithspringboot.flink.cluster.FlinkCluster;
import com.engineeringwithspringboot.flink.cluster.FlinkProperties;
import com.engineeringwithspringboot.flink.cluster.FlinkRest;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Jobs;
import com.engineeringwithspringboot.flink.scaling.Rescaler;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.flink.api.common.JobID;
import org.springframework.web.bind.annotation.*;

/** Start, checkpoint, crash and inspect Flink jobs. The dashboard at :8081 shows the same jobs. */
@RestController
class JobController {

    private final Map<String, ClickJob> jobs;
    private final Map<String, Rescaler> rescalers;
    private final Jobs starter;
    private final FlinkCluster cluster;
    private final FlinkRest rest;
    private final ClickProducer producer;
    private final FlinkProperties properties;

    JobController(Map<String, ClickJob> jobs, Map<String, Rescaler> rescalers, Jobs starter, FlinkCluster cluster, FlinkRest rest,
                  ClickProducer producer, FlinkProperties properties) {
        this.jobs = jobs;
        this.rescalers = rescalers;
        this.starter = starter;
        this.cluster = cluster;
        this.rest = rest;
        this.producer = producer;
        this.properties = properties;
    }

    /**
     * Starts a job over a clicks topic ({@code clicks} unless given); its results carry
     * {@code run} = strategy + a random suffix.
     */
    @PostMapping("/jobs")
    Map<String, String> start(@RequestParam String strategy,
                              @RequestParam(defaultValue = ClickController.TOPIC) String topic) {
        var job = pick(jobs, strategy);
        producer.createTopic(topic, properties.parallelism());
        var ctx = starter.context(strategy + "-" + java.util.UUID.randomUUID().toString().substring(0, 8), topic);
        var jobId = starter.start(job, ctx);
        return Map.of("jobId", jobId.toHexString(), "run", ctx.runId());
    }

    /** What Flink reports about the job: vertices, records, checkpoints, restarts. */
    @GetMapping("/jobs/{jobId}")
    Map<String, Object> report(@PathVariable String jobId) {
        var id = JobID.fromHexString(jobId);
        var report = new LinkedHashMap<String, Object>();
        report.put("status", cluster.status(id).name());
        report.put("restarts", rest.restarts(id));
        var vertices = rest.job(id).get("vertices");
        report.put("vertices", vertices);
        var perSubtask = new LinkedHashMap<String, Object>();
        vertices.forEach(v -> perSubtask.put(v.get("name").asString(),
                rest.perSubtask(id, v.get("name").asString(), "numRecordsIn")));
        report.put("recordsInPerSubtask", perSubtask);
        report.put("checkpoints", rest.checkpoints(id));
        return report;
    }

    /** Episode 8: {@code ?strategy=savepoint-rescale} or {@code restart-fresh}. */
    @PostMapping("/jobs/{jobId}/rescale")
    Map<String, String> rescale(@PathVariable String jobId, @RequestParam String strategy,
                                @RequestParam int parallelism) {
        int slots = properties.taskManagers() * properties.slotsPerTaskManager();
        if (parallelism < 1 || parallelism > slots) {   // checked before the job is stopped
            throw new IllegalArgumentException("parallelism must be 1.." + slots + ", was " + parallelism);
        }
        var newJob = pick(rescalers, strategy).rescale(JobID.fromHexString(jobId), parallelism);
        return Map.of("jobId", newJob.toHexString());
    }

    @PostMapping("/jobs/{jobId}/checkpoint")
    Map<String, Long> checkpoint(@PathVariable String jobId) {
        return Map.of("checkpointId", cluster.checkpoint(JobID.fromHexString(jobId)));
    }

    @DeleteMapping("/jobs/{jobId}")
    void cancel(@PathVariable String jobId) {
        cluster.cancel(JobID.fromHexString(jobId));
    }

    /** Kills every TaskManager and starts fresh ones: running jobs restore from their last checkpoint. */
    @PostMapping("/cluster/crash")
    void crash() throws Exception {
        cluster.crashTaskManagers();
    }
}
