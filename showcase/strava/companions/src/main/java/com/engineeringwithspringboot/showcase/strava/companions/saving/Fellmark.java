package com.engineeringwithspringboot.showcase.strava.companions.saving;

import com.engineeringwithspringboot.showcase.strava.companions.CompanionsProperties;
import com.engineeringwithspringboot.showcase.strava.companions.support.Link;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Fellmark's public API, as any phone uses it. Every request may be sent twice. */
@Component
public class Fellmark {

    private final RestClient saving;
    private final RestClient live;
    private final JsonMapper json;
    private final int attempts;
    private final Duration backoff;
    private final Link link = new Link("Fellmark");
    private final Link liveLink = new Link("Fellmark's live sharing");

    Fellmark(RestClient.Builder http, JsonMapper json, CompanionsProperties properties) {
        this.saving = client(http, properties, properties.saveTimeout());
        this.live = client(http, properties, properties.liveTimeout());
        this.json = json;
        this.attempts = properties.saveAttempts();
        this.backoff = properties.saveBackoff();
    }

    private static RestClient client(RestClient.Builder http, CompanionsProperties properties, Duration timeout) {
        var connections = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout).build();
        var requests = new JdkClientHttpRequestFactory(connections);
        requests.setReadTimeout(timeout);
        // Whole bodies: streamed ones of 30 KB and more now and then get stuck in this client (spring-framework#37905).
        return http.clone().baseUrl(properties.fellmarkUrl()).requestFactory(requests).bufferContent((uri, method) -> true).build();
    }

    /** Once. */
    public Answer ask(String athleteId, HttpMethod method, String path, Object body) {
        return send(saving, link, athleteId, method, path, body);
    }

    /** As often as it takes to get an answer that settles it, up to four times, with growing pauses. */
    public Answer askPatiently(String athleteId, HttpMethod method, String path, Object body) {
        var pause = backoff;
        for (int attempt = 1; ; attempt++) {
            var answer = ask(athleteId, method, path, body);
            if (answer.then() != Answer.Then.AGAIN || attempt >= attempts || !paused(pause)) {
                return answer;
            }
            pause = pause.multipliedBy(2);
        }
    }

    /** Whether the live update arrived. */
    public boolean share(String athleteId, Object update) {
        return send(live, liveLink, athleteId, HttpMethod.POST, "/api/athletes/" + athleteId + "/live", update).then() == Answer.Then.GO_ON;
    }

    private Answer send(RestClient client, Link link, String athleteId, HttpMethod method, String path, Object body) {
        try {
            // As an address, not a template: else each activity's would be a label of the metrics, a series of its own for good.
            var request = client.method(method).uri(URI.create(path)).header("X-Acting-As", athleteId);
            if (body != null) {
                request.body(body);
            }
            var answer = request.exchange((sent, response) -> new Answer(response.getStatusCode().value(), read(response)));
            if (answer.status() >= 500) {
                link.failed("it answered " + answer.status() + " " + answer.code());
            } else {
                link.answered();
            }
            return answer;
        } catch (RestClientException e) {
            if (!Thread.currentThread().isInterrupted()) {
                link.failed(e.getMostSpecificCause().getClass().getSimpleName());
            }
            return Answer.NONE;
        }
    }

    private JsonNode read(ClientHttpResponse response) throws IOException {
        var bytes = response.getBody().readAllBytes();
        try {
            return bytes.length == 0 ? null : json.readTree(bytes);
        } catch (JacksonException e) {
            return null;                                       // a page of somebody between us and Fellmark
        }
    }

    /** Between half and all of it, so that phones that lost the server together don't come back together. */
    private static boolean paused(Duration most) {
        try {
            Thread.sleep(most.toMillis() / 2 + ThreadLocalRandom.current().nextLong(most.toMillis() / 2 + 1));
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
