package com.engineeringwithspringboot.uber.city.phone;

import com.engineeringwithspringboot.uber.city.CityProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** The driver app's calls, all through the system's front door. */
@Component
class Gateway {

    private static final Logger log = LoggerFactory.getLogger(Gateway.class);

    private final RestClient http;

    Gateway(RestClient.Builder http, CityProperties properties) {
        var requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        requests.setReadTimeout(Duration.ofSeconds(6));
        this.http = http.clone().baseUrl(properties.gatewayUrl().toString()).requestFactory(requests)
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> { }).build();
    }

    /** Sent once: the next ping makes up for a lost one. */
    boolean ping(String driverId, String session, long seq, double lat, double lng) {
        return send("ping", () -> http.post().uri("/v1/drivers/location").header("X-User-Id", driverId)
                .body(Map.of("session", session, "seq", seq, "lat", lat, "lng", lng))
                .retrieve().toBodilessEntity().getStatusCode().value()) == 204;
    }

    /** The status: 200 the ride is yours, 204 declined, 409 too late, 0 no answer. */
    int answer(String driverId, UUID rideId, UUID offerId, boolean accept) {
        return send("answer", () -> http.patch().uri("/v1/rides/{ride}", rideId).header("X-User-Id", driverId)
                .body(Map.of("offerId", offerId, "answer", accept ? "ACCEPT" : "DECLINE"))
                .retrieve().toBodilessEntity().getStatusCode().value());
    }

    int step(String driverId, UUID rideId, String step) {
        return send(step, () -> http.post().uri("/v1/rides/{ride}/" + step, rideId).header("X-User-Id", driverId)
                .retrieve().toBodilessEntity().getStatusCode().value());
    }

    private static int send(String what, java.util.function.IntSupplier call) {
        try {
            return call.getAsInt();
        } catch (ResourceAccessException e) {
            log.debug("{}: no answer: {}", what, e.toString());
            return 0;
        }
    }
}
