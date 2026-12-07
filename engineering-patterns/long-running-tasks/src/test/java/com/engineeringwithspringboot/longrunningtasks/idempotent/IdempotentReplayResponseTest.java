package com.engineeringwithspringboot.longrunningtasks.idempotent;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.longrunningtasks.ExportContractSupport;
import com.engineeringwithspringboot.longrunningtasks.export.Job;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Episode 5, over HTTP: a click repeated after the export finished gets the finished job back,
 * with its real status and result, not a fresh-looking {@code PENDING}.
 */
class IdempotentReplayResponseTest extends ExportContractSupport {

    @LocalServerPort
    int port;

    @Override
    protected String strategyKey() {
        return "idempotent";
    }

    @Test
    void aReplayAfterCompletion_reportsTheCompletedJob() throws Exception {
        long account = newAccount();
        try (var client = HttpClient.newHttpClient()) {
            var first = post(client, account, "replay-" + account);
            assertThat(first.statusCode()).isEqualTo(202);
            long job = jobsOf(account).getFirst().id();
            awaitStatus(job, Job.Status.COMPLETED, Duration.ofSeconds(10));

            var replay = post(client, account, "replay-" + account);

            assertThat(replay.headers().firstValue("Location")).contains("/jobs/" + job);
            assertThat(replay.body()).as("replay response")
                    .contains("\"jobId\":" + job)
                    .contains("\"status\":\"COMPLETED\"")
                    .contains("\"result\":\"export-" + job + ".csv");
        }
    }

    private HttpResponse<String> post(HttpClient client, long account, String key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:%d/exports?strategy=idempotent".formatted(port)))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString("{\"accountId\": %d, \"pages\": 2}".formatted(account)))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
