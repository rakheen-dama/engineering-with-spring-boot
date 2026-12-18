package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;

/** The signature covers the bytes as they were sent, so one of them changed is an event refused. */
class WebhookTest extends EdgeTest {

    private static final String SIGNATURE = "t=1797602607,v0=abc,v1=" + "0".repeat(64) + ",v1=" + "f".repeat(64);

    /** Odd whitespace, escapes, a number that isn't written as Java would, accents, an emoji, and bytes that aren't UTF-8. */
    private static final byte[] ODD = bytes("\r\n {\t\"id\" :\"evt_a\", \"note\":\"Caf\u00e9 \\u00e9 \\/ \ud83d\udcb8\",\r\n  \"n\":1.50e+01 , \"n\":0}\n\n ",
            "c3 28 00 ff fe");

    @ParameterizedTest
    @ValueSource(strings = {"application/json", "application/json; charset=ISO-8859-1", "application/x-www-form-urlencoded",
            "multipart/form-data; boundary=x", "text/plain"})
    void theBodyAndItsSignatureArriveAsTheyWere(String type) {
        for (var body : new HttpRequest.BodyPublisher[] {BodyPublishers.ofByteArray(ODD),
                BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(ODD))}) {      // in one piece, and in chunks
            SERVICES.reset();
            assertThat(send(event(body, type)).statusCode()).isEqualTo(200);

            var forwarded = SERVICES.onlyOne();
            assertThat(forwarded.service()).isEqualTo("funding-service");
            assertThat(forwarded.target()).isEqualTo("/webhooks/payments");
            assertThat(forwarded.body()).isEqualTo(ODD);
            assertThat(forwarded.headers().get("Network-Signature")).containsExactly(SIGNATURE);
            assertThat(forwarded.headers().getContentType().equalsTypeAndSubtype(MediaType.parseMediaType(type))).isTrue();
        }
    }

    @Test
    void aFormsFieldsStayInTheBody() {
        var form = bytes("a=1&b=%7E&a=2", "");
        assertThat(send(event(BodyPublishers.ofByteArray(form), "application/x-www-form-urlencoded")).statusCode())
                .isEqualTo(200);

        assertThat(SERVICES.onlyOne().target()).isEqualTo("/webhooks/payments");
        assertThat(SERVICES.onlyOne().body()).isEqualTo(form);
    }

    @Test
    void itComesFromNobodyWhateverItSays() {
        assertThat(send(event(BodyPublishers.ofByteArray(ODD), "application/json").header("X-Acting-As", ADA)
                .header("X-User-Id", OPERATOR).header("X-Caller-Token", "forged")).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().headers().get("X-User-Id")).isNull();
        assertThat(SERVICES.onlyOne().headers().get("X-Acting-As")).isNull();
        assertThat(SERVICES.onlyOne().headers().get("X-Caller-Token")).containsExactly("token-funding-service");
    }

    @Test
    void theAnswerIsTheServices() {
        SERVICES.answer("funding-service", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        assertThat(send(event(BodyPublishers.ofByteArray(ODD), "application/json")).statusCode()).isEqualTo(204);
    }

    private HttpRequest.Builder event(HttpRequest.BodyPublisher body, String type) {
        return HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + "/webhooks/payments")).POST(body)
                .header("Content-Type", type).header("Network-Signature", SIGNATURE);
    }

    private static byte[] bytes(String text, String hex) {
        var out = new java.io.ByteArrayOutputStream();
        out.writeBytes(text.getBytes(UTF_8));
        out.writeBytes(HexFormat.ofDelimiter(" ").parseHex(hex));
        return out.toByteArray();
    }
}
