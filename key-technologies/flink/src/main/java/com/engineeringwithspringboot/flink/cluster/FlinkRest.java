package com.engineeringwithspringboot.flink.cluster;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.apache.flink.api.common.JobID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Reads what Flink itself reports, through the same REST API the dashboard uses: the job's vertices,
 * per-subtask metrics, checkpoint statistics and restarts. Contracts assert on these numbers.
 */
@Component
public class FlinkRest {

    private final FlinkCluster cluster;
    private volatile RestClient client;

    public FlinkRest(FlinkCluster cluster) {
        this.cluster = cluster;
    }

    /** {@code GET /jobs/:id}: state, and every vertex (a chain of operators) with its parallelism. */
    public JsonNode job(JobID job) {
        return get("/jobs/{job}", job);
    }

    /** The id of the vertex whose name contains {@code name}, e.g. "Source: clicks". */
    public String vertexId(JobID job, String name) {
        return vertex(job, name).get("id").asString();
    }

    public JsonNode vertex(JobID job, String name) {
        for (var vertex : job(job).get("vertices")) {
            if (vertex.get("name").asString().contains(name)) return vertex;
        }
        throw new IllegalArgumentException("no vertex named like '" + name + "' in " + job(job).get("vertices"));
    }

    /** Every metric name a vertex's subtasks report, e.g. {@code numRecordsIn}, {@code window.numLateRecordsDropped}. */
    public List<String> metricNames(JobID job, String vertex) {
        var names = new ArrayList<String>();
        get("/jobs/{job}/vertices/{vertex}/subtasks/metrics", job, vertexId(job, vertex))
                .forEach(m -> names.add(m.get("id").asString()));
        return names;
    }

    /** A metric summed over the vertex's subtasks; 0 if no subtask reports it yet. */
    public long sum(JobID job, String vertex, String metric) {
        var values = get("/jobs/{job}/vertices/{vertex}/subtasks/metrics?get={metric}&agg=sum",
                job, vertexId(job, vertex), metric);
        return values.isEmpty() ? 0 : (long) values.get(0).get("sum").asDouble();
    }

    /** A metric's minimum over the vertex's subtasks, e.g. the operator's input watermark. */
    public long min(JobID job, String vertex, String metric) {
        var values = get("/jobs/{job}/vertices/{vertex}/subtasks/metrics?get={metric}&agg=min",
                job, vertexId(job, vertex), metric);
        return values.isEmpty() ? Long.MIN_VALUE : (long) values.get(0).get("min").asDouble();
    }

    /** A metric per subtask, in subtask order. */
    public List<Long> perSubtask(JobID job, String vertex, String metric) {
        var node = vertex(job, vertex);
        int parallelism = node.get("parallelism").asInt();
        var ids = IntStream.range(0, parallelism).mapToObj(i -> i + "." + metric).collect(Collectors.joining(","));
        var values = get("/jobs/{job}/vertices/{vertex}/metrics?get={ids}", job, node.get("id").asString(), ids);
        var result = new ArrayList<Long>();
        for (int i = 0; i < parallelism; i++) {
            long value = 0;
            for (var v : values) {
                if (v.get("id").asString().equals(i + "." + metric)) value = (long) Double.parseDouble(v.get("value").asString());
            }
            result.add(value);
        }
        return result;
    }

    /** {@code GET /jobs/:id/checkpoints}: counts (completed, restored, failed) and the latest ones. */
    public JsonNode checkpoints(JobID job) {
        return get("/jobs/{job}/checkpoints", job);
    }

    /** One checkpoint, with the state size each vertex wrote. */
    public JsonNode checkpoint(JobID job, long checkpointId) {
        return get("/jobs/{job}/checkpoints/details/{id}", job, checkpointId);
    }

    /** Bytes of state the vertex holds in checkpoint {@code checkpointId} (full size, not the increment). */
    public long stateSize(JobID job, long checkpointId, String vertex) {
        return checkpoint(job, checkpointId).get("tasks").get(vertexId(job, vertex)).get("state_size").asLong();
    }

    /** How many times the job restarted after a failure. */
    public long restarts(JobID job) {
        var values = get("/jobs/{job}/metrics?get=numRestarts", job);
        return values.isEmpty() ? 0 : Long.parseLong(values.get(0).get("value").asString());
    }

    private JsonNode get(String path, Object... variables) {
        return client().get().uri(path, variables).retrieve().body(JsonNode.class);
    }

    private RestClient client() {
        if (client == null) client = RestClient.create(cluster.restAddress().toString());
        return client;
    }
}
