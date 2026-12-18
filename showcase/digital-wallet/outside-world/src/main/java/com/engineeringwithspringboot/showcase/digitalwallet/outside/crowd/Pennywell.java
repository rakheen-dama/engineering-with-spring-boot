package com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.OutsideProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Http;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * Pennywell's public API, as any customer's app uses it. Not instrumented: a rush makes tens of thousands of calls, so
 * only a share of the payments asks to be traced ({@code traceparent} says so, and everyone follows it).
 */
@Component
class Pennywell {

    /** @param status 0 when there was no answer, or one that says nothing about what happened (5xx) */
    record Answer(int status, JsonNode body) {

        static final Answer NONE = new Answer(0, MissingNode.getInstance());

        boolean none() {
            return status == 0;
        }

        String code() {
            return body.path("code").asString("");
        }
    }

    record Person(String userId, String handle, String kind) {
    }

    private static final Duration CONNECT = Duration.ofSeconds(2);

    private final RestClient patient;
    private final RestClient quick;
    private final JsonMapper json;
    private final double traceShare;

    Pennywell(OutsideProperties properties, JsonMapper json) {
        var crowd = properties.crowd();
        this.patient = Http.client(RestClient.builder(), crowd.url(), CONNECT, crowd.callTimeout());
        this.quick = Http.client(RestClient.builder(), crowd.url(), crowd.lookTimeout(), crowd.lookTimeout());
        this.json = json;
        this.traceShare = crowd.traceShare();
    }

    /** Looks somebody up as the account switcher does. */
    Answer people(String handle) {
        return call(patient, HttpMethod.GET, "/api/switcher/people?q=" + handle, null, null, null, untraced());
    }

    /** From an answer of {@link #people}: whoever has exactly this handle. */
    static Optional<Person> named(String handle, Answer people) {
        return people.body().path("items").valueStream().filter(p -> p.path("handle").asString("").equals(handle))
                .findFirst().map(p -> new Person(p.path("userId").asString(), handle, p.path("kind").asString()));
    }

    Answer get(String userId, String path) {
        return call(patient, HttpMethod.GET, path, userId, null, null, untraced());
    }

    Answer post(String userId, String path, String key, Map<String, ?> body) {
        return call(patient, HttpMethod.POST, path, userId, key, body, untraced());
    }

    Answer pay(String userId, String to, long amount, String key, String trace) {
        return call(patient, HttpMethod.POST, "/api/transfers", userId, key, Map.of("to", to, "amount", amount), trace);
    }

    /** What somebody has now; empty when there is no answer soon. */
    Optional<Long> balance(String handle) {
        return named(handle, call(quick, HttpMethod.GET, "/api/switcher/people?q=" + handle, null, null, null, untraced()))
                .map(person -> call(quick, HttpMethod.GET, "/api/wallet", person.userId(), null, null, untraced()))
                .filter(answer -> answer.status() == 200)
                .map(answer -> answer.body().path("balance").asLong());
    }

    /** For one payment and its repeats: traced or not, by the share that is configured. */
    String trace() {
        return traceparent(ThreadLocalRandom.current().nextDouble() < traceShare);
    }

    private static String untraced() {
        return traceparent(false);
    }

    private static String traceparent(boolean sampled) {
        var random = ThreadLocalRandom.current();
        return "00-%016x%016x-%016x-%s".formatted(random.nextLong(), random.nextLong() | 1, random.nextLong() | 1,
                sampled ? "01" : "00");
    }

    private Answer call(RestClient client, HttpMethod method, String path, String userId, String key, Map<String, ?> body,
                        String trace) {
        try {
            var request = client.method(method).uri(path).header("traceparent", trace)
                    .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON);
            if (userId != null) {
                request.header("X-Acting-As", userId);
            }
            if (key != null) {
                request.header("Idempotency-Key", key);
            }
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsString(body));
            }
            var answer = request.retrieve().onStatus(s -> true, (rq, rs) -> { }).toEntity(String.class);
            return answer.getStatusCode().is5xxServerError() ? Answer.NONE
                    : new Answer(answer.getStatusCode().value(), read(answer.getBody()));
        } catch (RestClientException e) {
            return Answer.NONE;
        }
    }

    private JsonNode read(String body) {
        try {
            return body == null ? MissingNode.getInstance() : json.readTree(body);
        } catch (JacksonException e) {
            return MissingNode.getInstance();
        }
    }
}
