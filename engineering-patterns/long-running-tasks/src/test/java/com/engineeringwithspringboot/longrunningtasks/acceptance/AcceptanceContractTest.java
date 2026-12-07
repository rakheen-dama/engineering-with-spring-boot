package com.engineeringwithspringboot.longrunningtasks.acceptance;

import com.engineeringwithspringboot.longrunningtasks.ExportContractSupport;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Episodes 1-2. A 3-second export, requested over HTTP by a client that gives up after 2
 * seconds (as a load balancer or an impatient user would) and then tries once more.
 * The user must get an answer before giving up, and one click must cost one render and one
 * "export ready" notification.
 */
public abstract class AcceptanceContractTest extends ExportContractSupport {

    static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(2);

    @LocalServerPort
    int port;

    @Test
    void aSlowExport_isAnsweredBeforeTheClientGivesUp_andRunsOnce() throws Exception {
        long account = newAccount();
        String body = "{\"accountId\": %d, \"pages\": 30, \"pageMillis\": 100}".formatted(account); // 3 s of work

        try (var client = HttpClient.newHttpClient()) {
            boolean answered = post(client, body);
            if (!answered) {
                post(client, body); // nothing came back: the user clicks again
            }

            boolean settled = settles(account, Duration.ofSeconds(20));
            var soft = new SoftAssertions();
            soft.assertThat(answered).as("the first request was answered within %s", CLIENT_TIMEOUT).isTrue();
            soft.assertThat(settled).as("every job of the account finished").isTrue();
            soft.assertThat(jobsOf(account)).as("jobs created for one user action").hasSize(1);
            soft.assertThat(renders(account)).as("renders started for one user action").isEqualTo(1);
            soft.assertThat(notifications(account)).as("'export ready' notifications sent").isEqualTo(1);
            soft.assertAll();
        }
    }

    /** @return true if the server answered (2xx) before the client gave up. */
    private boolean post(HttpClient client, String body) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:%d/exports?strategy=%s".formatted(port, strategyKey())))
                .timeout(CLIENT_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            return status / 100 == 2;
        } catch (HttpTimeoutException e) {
            return false;
        }
    }
}
