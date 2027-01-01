package com.engineeringwithspringboot.showcase.topk.desks.handingin;

import com.engineeringwithspringboot.showcase.topk.desks.DesksProperties;
import com.engineeringwithspringboot.showcase.topk.desks.OnlyInTheDemo;
import com.engineeringwithspringboot.showcase.topk.desks.books.Sealed;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Dueslip as anybody outside knows it: its front door and its public board. With Apache HttpClient, as the gateway: the JDK's
 * now and then stalls on bodies of 30 KB and more.
 */
@OnlyInTheDemo
@Component
public class Dueslip {

    private static final int AT_ONCE = 64;                     // one for each desk, and the board
    private static final Set<Integer> NEVER_AGAIN = Set.of(400, 401, 403, 413, 415, 422);

    /** A window's bounds (null: none), how far it is counted, and its titles' loans. */
    public record Board(Instant start, Instant end, Instant countedUpTo, Map<String, Long> loans) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record BoardAnswer(Instant start, Instant end, Instant countedUpTo, List<Row> titles) {

        @JsonIgnoreProperties(ignoreUnknown = true)
        private record Row(String titleId, long loans) {
        }
    }

    private final Passes passes;
    private final JsonMapper json;
    private final RestClient door;
    private final RestClient board;

    Dueslip(DesksProperties properties, Passes passes, JsonMapper json, RestClient.Builder traced) {
        this.passes = passes;
        this.json = json;
        var requests = requests(properties.giveUpAfter());
        this.door = traced.clone().baseUrl(properties.dueslipUrl().toString()).requestFactory(requests).build();
        this.board = RestClient.builder().baseUrl(properties.dueslipUrl().toString()).requestFactory(requests).build();     // asks often: no traces
    }

    private static ClientHttpRequestFactory requests(Duration giveUpAfter) {
        return ClientHttpRequestFactoryBuilder.httpComponents()
                .withHttpClientCustomizer(client -> client.disableAutomaticRetries().disableRedirectHandling().disableCookieManagement()
                        .evictIdleConnections(TimeValue.ofSeconds(10)))
                .withConnectionManagerCustomizer(pool -> pool.setMaxConnPerRoute(AT_ONCE).setMaxConnTotal(AT_ONCE))
                .withConnectionConfigCustomizer(connection -> connection.setValidateAfterInactivity(TimeValue.ZERO_MILLISECONDS))
                .withDefaultRequestConfigCustomizer(request -> request.setConnectionRequestTimeout(Timeout.ofSeconds(2)))
                .build(HttpClientSettings.defaults().withConnectTimeout(Duration.ofSeconds(2)).withReadTimeout(giveUpAfter));
    }

    Answer handIn(Sealed request) {
        try {
            return door.post().uri("/v1/loans").header(HttpHeaders.AUTHORIZATION, "Bearer " + passes.of(request.deskId()))
                    .header("Idempotency-Key", request.key().toString()).contentType(MediaType.APPLICATION_JSON).body(request.body())
                    .exchange((sent, answer) -> read(answer));
        } catch (RestClientException e) {
            return new Answer.Unknown(e.getMostSpecificCause().getClass().getSimpleName());
        }
    }

    private Answer read(ClientHttpResponse answer) throws IOException {
        int status = answer.getStatusCode().value();
        var body = json(answer);
        if (status == 202) {
            try {
                return new Answer.Accepted(Instant.parse(body.path("acceptedAt").asString("")));
            } catch (DateTimeException e) {
                return new Answer.Unknown("202 without its time");
            }
        }
        var why = status + " " + body.path("code").asString("without a code");
        return NEVER_AGAIN.contains(status) ? new Answer.Refused(why) : new Answer.Unknown(why);
    }

    private JsonNode json(ClientHttpResponse answer) throws IOException {
        try {
            return json.readTree(answer.getBody().readAllBytes());
        } catch (JacksonException e) {
            return json.createObjectNode();
        }
    }

    /** The first 1,000 titles of a window, or a RestClientException. */
    public Board board(String window) {
        var answer = board.get().uri("/v1/board/{window}?limit=1000", window).retrieve().body(BoardAnswer.class);
        if (answer == null || answer.countedUpTo() == null || answer.titles() == null) {
            throw new RestClientException("a board without its figures");
        }
        return new Board(answer.start(), answer.end(), answer.countedUpTo(),
                answer.titles().stream().collect(Collectors.toMap(BoardAnswer.Row::titleId, BoardAnswer.Row::loans)));
    }
}
