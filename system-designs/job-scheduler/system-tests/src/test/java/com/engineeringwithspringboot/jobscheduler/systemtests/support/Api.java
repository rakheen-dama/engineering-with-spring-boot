package com.engineeringwithspringboot.jobscheduler.systemtests.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The system as its users see it, as somebody. */
public final class Api {

    public record Response(int status, JsonNode body) {

        public JsonNode ok() {
            if (status / 100 != 2) {
                throw new AssertionError("answered " + status + ": " + body);
            }
            return body;
        }
    }

    public record Run(String runId, String jobId, Instant due, String status, int attempt, String error) {
    }

    public record Page(List<Run> runs, String next) {
    }

    private final RestClient http;

    public Api(URI service) {
        // Every call of the tests has a timeout too: a service that stops answering fails the test.
        var requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requests.setReadTimeout(Duration.ofSeconds(30));
        this.http = RestClient.builder().baseUrl(service.toString()).requestFactory(requests).build();
    }

    public Response call(HttpMethod method, String as, String path, Object body) {
        var request = http.method(method).uri(path).header("X-User-Id", as);
        if (body != null) {
            request.body(body);
        }
        return request.exchange((q, response) -> {
            var bytes = response.getBody().readAllBytes();
            return new Response(response.getStatusCode().value(),
                    bytes.length == 0 ? null : JsonMapper.shared().readTree(bytes));
        });
    }

    public Response tryCreate(String user, Map<String, ?> job) {
        return call(HttpMethod.POST, user, "/v1/jobs", job);
    }

    /** {@code when}: at, cron, zone, overlap, windowMinutes. */
    public String create(String user, String task, String note, Map<String, ?> when) {
        var job = new HashMap<String, Object>(when);
        job.put("task", task);
        job.put("parameters", Map.of("note", note));
        return tryCreate(user, job).ok().get("jobId").asString();
    }

    /** The new job's id, as with the others. */
    public String now(String user, String task, String note) {
        return create(user, task, note, Map.of());
    }

    public String at(String user, String task, String note, Instant due) {
        return create(user, task, note, Map.of("at", due.toString()));
    }

    public String cron(String user, String task, String note, String cron, String zone) {
        return create(user, task, note, Map.of("cron", cron, "zone", zone));
    }

    public Page runs(String user, String query) {
        var body = call(HttpMethod.GET, user, "/v1/runs?" + query, null).ok();
        return new Page(body.get("runs").valueStream().map(r -> new Run(r.get("runId").asString(),
                r.get("jobId").asString(), Instant.parse(r.get("due").asString()), r.get("status").asString(),
                r.get("attempt").asInt(), r.get("error").isNull() ? null : r.get("error").asString())).toList(),
                body.get("next").isNull() ? null : body.get("next").asString());
    }

    /** All of them, page by page, the latest due first. */
    public List<Run> runs(String user) {
        var all = new ArrayList<Run>();
        String next = "";
        do {
            var page = runs(user, "size=100&before=" + next);
            all.addAll(page.runs());
            next = page.next();
        } while (next != null);
        return all;
    }

    /** Of the user's only run. */
    public String status(String user) {
        var runs = runs(user);
        if (runs.size() != 1) {
            throw new AssertionError("not one run: " + runs);
        }
        return runs.getFirst().status();
    }
}
