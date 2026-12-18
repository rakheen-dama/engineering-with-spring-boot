package com.engineeringwithspringboot.showcase.paymentsystem.vault.network;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.VaultProperties;
import java.net.http.HttpClient;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The connection to the card network: a private link speaking ISO 8583 in real life, JSON over HTTP to the stand-in. The
 * timeout is a deadline for the whole call, and no call is repeated: without a clear answer the network may or may not
 * have charged, and finding out is reconciliation's work.
 */
@Component
public class NetworkClient {

    public record Request(String reference, String order, String merchant, String pan, int expMonth, int expYear,
                          long amount, String currency) {

        @Override
        public String toString() {
            return "Request[" + reference + "]";
        }
    }

    public record Answer(boolean approved, String authCode, String declineCode) {
    }

    private record Authorization(String reference, String status, String authCode, String declineCode) {
    }

    private static final Logger log = LoggerFactory.getLogger(NetworkClient.class);
    private static final int MAX_ANSWER = 64 * 1024;

    private final RestClient rest;
    private final JsonMapper json;

    NetworkClient(RestClient.Builder builder, JsonMapper json, VaultProperties properties) {
        var network = properties.network();
        // Spring applies this factory's read timeout to the whole exchange; SimpleClientHttpRequestFactory's is per read.
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(network.connectTimeout()).build());
        requests.setReadTimeout(network.timeout());
        this.rest = builder.baseUrl(network.url().toString()).requestFactory(requests)
                .defaultHeader("X-Caller-Token", network.token()).build();
        this.json = json.rebuild().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    /** Empty: no clear answer. Never an exception, whose text might quote what the network sent. */
    public Optional<Answer> authorize(Request request) {
        byte[] body;
        try {
            body = rest.post().uri("/authorizations").contentType(MediaType.APPLICATION_JSON).body(request)
                    .exchange((sent, response) -> response.getStatusCode().isSameCodeAs(HttpStatus.OK)
                            ? response.getBody().readNBytes(MAX_ANSWER) : new byte[0]);
        } catch (RestClientException e) {
            return noAnswer(request, e.getClass().getSimpleName());
        }
        return read(body).filter(a -> request.reference().equals(a.reference())).flatMap(NetworkClient::verdict)
                .or(() -> noAnswer(request, "an answer that isn't one"));
    }

    private Optional<Authorization> read(byte[] body) {
        try {
            return Optional.ofNullable(json.readValue(body, Authorization.class));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    /** {@code reversed}: the network had been told to void this charge before it came, so it refuses it. */
    private static Optional<Answer> verdict(Authorization authorization) {
        return switch (authorization.status()) {
            case "approved" -> Optional.of(new Answer(true, authorization.authCode(), null));
            case "declined" -> Optional.of(new Answer(false, null, authorization.declineCode()));
            case "reversed" -> Optional.of(new Answer(false, null, "reversed"));
            case null, default -> Optional.empty();
        };
    }

    private static Optional<Answer> noAnswer(Request request, String why) {
        log.warn("{}: no answer from the card network ({})", request.reference(), why);
        return Optional.empty();
    }
}
