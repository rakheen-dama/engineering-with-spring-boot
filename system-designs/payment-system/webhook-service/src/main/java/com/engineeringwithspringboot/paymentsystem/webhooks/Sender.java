package com.engineeringwithspringboot.paymentsystem.webhooks;

import java.time.Duration;
import java.time.InstantSource;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * One signed POST to a merchant's endpoint, with a timeout. A 2xx is delivered; anything else, including a redirect
 * (not followed), is a failed attempt.
 */
@Component
class Sender {

    private final RestClient http;
    private final Egress egress;
    private final InstantSource clock;

    Sender(RestClient.Builder builder, WebhooksProperties properties, Egress egress, InstantSource clock) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(properties.delivery().timeout());
        this.http = builder.clone().requestFactory(requests).build();
        this.egress = egress;
        this.clock = clock;
    }

    void send(String url, String secret, String eventId, String payload) {
        var uri = egress.check(url);
        var status = http.post().uri(uri).contentType(MediaType.APPLICATION_JSON)
                .header(Signer.HEADER, Signer.header(secret, clock.instant().getEpochSecond(), payload))
                .header("Payments-Event-Id", eventId)
                .body(payload).retrieve().toBodilessEntity().getStatusCode();
        if (!status.is2xxSuccessful()) {
            throw new IllegalStateException("endpoint answered " + status.value());
        }
    }
}
