package com.engineeringwithspringboot.showcase.topk.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Anybody at the public API: a reader, the page, or a desk with its pass. */
record Caller(String url) {

    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    private static final JsonMapper JSON = JsonMapper.shared();

    JsonNode get(String path) {
        return JSON.readTree(text(path));
    }

    String text(String path) {
        var answer = send(request(path).GET());
        notNow(answer);
        assertThat(answer.statusCode()).as("GET %s: %s", path, answer.body()).isEqualTo(200);
        return answer.body();
    }

    /** 502, 503 and 504 pass: {@link #await} waits them out, within its limit. */
    static final class NotNow extends RuntimeException {
        NotNow(String what) {
            super(what);
        }
    }

    static ConditionFactory await() {
        return Awaitility.await().ignoreExceptionsInstanceOf(NotNow.class);
    }

    private static void notNow(HttpResponse<String> answer) {
        if (answer.statusCode() >= 502) {
            throw new NotNow(answer.statusCode() + " " + answer.body());
        }
    }

    /** One of the stand-in's buttons, pressed until it is heard. 409: the comparison that a lost answer has begun. */
    JsonNode press(String method, String button, Map<String, ?> body) {
        var answer = await().until(() -> {
            var request = request("/api/demo/" + button).method(method, body == null ? BodyPublishers.noBody() : json(body));
            var heard = send(body == null ? request : request.header("Content-Type", "application/json"));
            notNow(heard);
            return heard;
        }, heard -> true);
        assertThat(answer.statusCode()).as("%s %s: %s", method, button, answer.body()).isIn(200, 202, 409);
        return JSON.readTree(answer.body());
    }

    record Loan(String titleId, Instant loanedAt) {
    }

    /** As a desk does it: the same request again until there is an answer that settles it. */
    HttpResponse<String> handIn(String deskId, String key, List<Loan> loans) {
        var body = Map.of("loans", loans.stream().map(loan -> Map.of("titleId", loan.titleId(), "loanedAt", loan.loanedAt().toString())).toList());
        return await().atMost(Duration.ofSeconds(30)).until(() -> {
            var answer = send(request("/v1/loans").POST(json(body)).header("Content-Type", "application/json").header("Idempotency-Key", key)
                    .header("Authorization", "Bearer " + pass(deskId)));
            notNow(answer);
            return answer;
        }, answer -> answer.statusCode() != 408);
    }

    static JsonNode read(HttpResponse<String> answer) {
        return JSON.readTree(answer.body());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(url + path)).timeout(Duration.ofSeconds(10));
    }

    private static HttpRequest.BodyPublisher json(Object body) {
        return BodyPublishers.ofString(JSON.writeValueAsString(body));
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            return HTTP.send(request.build(), BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** contracts/desk-pass.md. */
    private static String pass(String deskId) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Dueslip.PASS_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return deskId + "." + Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(("desk-pass:v1:" + deskId).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
