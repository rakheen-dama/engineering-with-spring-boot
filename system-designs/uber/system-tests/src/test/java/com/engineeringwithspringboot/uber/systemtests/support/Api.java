package com.engineeringwithspringboot.uber.systemtests.support;

import com.engineeringwithspringboot.uber.city.Place;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The rider's app (and anybody else who can reach the gateway). Its calls have timeouts too. */
public final class Api {

    public record Answer(int status, String body) {

        public JsonNode json() {
            return JSON.readTree(body);
        }
    }

    public record Ride(UUID rideId, String status, String driverId) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient http;

    public Api(URI base) {
        var requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requests.setReadTimeout(Duration.ofSeconds(30));
        this.http = RestClient.builder().baseUrl(base.toString()).requestFactory(requests)
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> { }).build();
    }

    public Answer call(HttpMethod method, String user, String path, Object body) {
        var request = http.method(method).uri(path).header("X-User-Id", user);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        var answer = request.retrieve().toEntity(String.class);
        return new Answer(answer.getStatusCode().value(), answer.getBody());
    }

    /** An estimate from here to a place five kilometres away. */
    public UUID fare(String rider, Place pickup) {
        var answer = call(HttpMethod.POST, rider, "/v1/fares",
                Map.of("pickup", pickup, "destination", pickup.plus(3_000, 4_000)));
        if (answer.status() != 201) {
            throw new IllegalStateException("no estimate: " + answer);
        }
        return UUID.fromString(answer.json().get("fareId").asString());
    }

    public Answer request(String rider, UUID fareId) {
        return call(HttpMethod.POST, rider, "/v1/rides", Map.of("fareId", fareId));
    }

    /** Estimate and request in one go: the ride's id. */
    public UUID ride(String rider, Place pickup) {
        return rideOf(request(rider, fare(rider, pickup)));
    }

    public static UUID rideOf(Answer answer) {
        if (answer.status() != 201 && answer.status() != 200) {
            throw new IllegalStateException("no ride: " + answer);
        }
        return UUID.fromString(answer.json().get("rideId").asString());
    }

    public Ride get(String user, UUID rideId) {
        var answer = call(HttpMethod.GET, user, "/v1/rides/" + rideId, null);
        if (answer.status() != 200) {
            throw new IllegalStateException("no such ride: " + answer);
        }
        var driver = answer.json().get("driverId");
        return new Ride(rideId, answer.json().get("status").asString(), driver.isNull() ? null : driver.asString());
    }

    public String status(String user, UUID rideId) {
        return get(user, rideId).status();
    }
}
