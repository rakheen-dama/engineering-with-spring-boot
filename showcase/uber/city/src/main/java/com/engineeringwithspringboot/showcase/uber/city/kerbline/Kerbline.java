package com.engineeringwithspringboot.showcase.uber.city.kerbline;

import com.engineeringwithspringboot.showcase.uber.city.CityProperties;
import com.engineeringwithspringboot.showcase.uber.city.support.OutageLog;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/** Kerbline's public API, as any phone uses it (contracts/phone.md). Every request may be sent twice. */
@Component
public class Kerbline {

    private static final Duration GIVEN_UP = Duration.ofSeconds(8);
    private static final Duration PING_GIVEN_UP = Duration.ofSeconds(2);
    private static final List<Duration> PAUSES = List.of(Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(2));

    private final HttpClient connections = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2)).executor(Executors.newVirtualThreadPerTaskExecutor()).build();
    private final OutageLog outage = new OutageLog(LoggerFactory.getLogger(Kerbline.class), "Kerbline");
    private final JsonMapper json;
    private final RestClient requests;
    private final RestClient polls;
    private final RestClient pings;

    Kerbline(RestClient.Builder http, JsonMapper json, CityProperties properties) {
        this.json = json;
        var phone = http.clone().baseUrl(properties.kerblineUrl().toString())
                .bufferContent((uri, method) -> true);              // the gateway wants to hear a body's length
        this.requests = phone.clone().requestFactory(givenUpAfter(GIVEN_UP)).build();
        // Hundreds of phones that ping and poll would bury everybody's requests in the traces: theirs aren't recorded.
        var quiet = phone.clone().observationRegistry(ObservationRegistry.NOOP).requestInterceptor((request, body, next) -> {
            var random = ThreadLocalRandom.current();
            request.getHeaders().set("traceparent", "00-%016x%016x-%016x-00".formatted(random.nextLong() | 1, random.nextLong(), random.nextLong() | 1));
            return next.execute(request, body);
        });
        this.polls = quiet.clone().requestFactory(givenUpAfter(GIVEN_UP)).build();
        this.pings = quiet.clone().requestFactory(givenUpAfter(PING_GIVEN_UP)).build();
    }

    private JdkClientHttpRequestFactory givenUpAfter(Duration most) {
        var factory = new JdkClientHttpRequestFactory(connections);
        factory.setReadTimeout(most);
        return factory;
    }

    /** A look at how things are, once: the next look is due soon. */
    public Answer look(String who, String path) {
        return send(polls, who, HttpMethod.GET, path, null);
    }

    /** A ping and the like, once, and given up after 2 s. */
    public Answer ping(String who, String path, Object body) {
        return send(pings, who, HttpMethod.POST, path, body);
    }

    /** Something that has to be said: again after 0.5, 1 and 2 s until an answer settles it. */
    public Answer say(String who, HttpMethod method, String path, Object body) {
        return say(who, method, path, body, () -> true);
    }

    /** @param worthIt asked before every further try */
    public Answer say(String who, HttpMethod method, String path, Object body, BooleanSupplier worthIt) {
        var answer = send(requests, who, method, path, body);
        for (var pause : PAUSES) {
            if (!answer.worthAnotherTry() || !paused(pause) || !worthIt.getAsBoolean()) {
                break;
            }
            answer = send(requests, who, method, path, body);
        }
        return answer;
    }

    @PreDestroy
    void close() {
        connections.shutdownNow();
    }

    private Answer send(RestClient client, String who, HttpMethod method, String path, Object body) {
        try {
            // As an address, not a template: else every ride's would be a label of the metrics, a series of its own for good.
            var request = client.method(method).uri(URI.create(path)).header("X-Acting-As", who);
            if (body != null) {
                request.body(body);
            }
            var answer = request.exchange((sent, response) -> new Answer(response.getStatusCode().value(), read(response)));
            outage.answered();
            return answer;
        } catch (RestClientException e) {
            if (notReached(e) && !Thread.currentThread().isInterrupted()) {
                outage.failed(e);
            }
            return Answer.NONE;
        }
    }

    private static boolean notReached(Throwable e) {
        for (var cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof HttpConnectTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private JsonNode read(ClientHttpResponse response) throws IOException {
        var bytes = response.getBody().readAllBytes();
        try {
            return bytes.length == 0 ? MissingNode.getInstance() : json.readTree(bytes);
        } catch (JacksonException e) {
            return MissingNode.getInstance();                       // a page of somebody between us and Kerbline
        }
    }

    private static boolean paused(Duration pause) {
        try {
            Thread.sleep(pause);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
