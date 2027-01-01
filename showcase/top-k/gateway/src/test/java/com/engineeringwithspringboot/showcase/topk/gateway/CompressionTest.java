package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** JSON and CSV from 2 KB on, for whoever takes it. */
class CompressionTest extends EdgeTest {

    @ParameterizedTest
    @CsvSource({"application/json, 10000, true", "text/csv;charset=UTF-8, 10000, true", "application/json, 1500, false", "text/plain, 10000, false"})
    void whatIsWorthIt(String type, int size, boolean compressed) throws Exception {
        var body = "\"" + "loan ".repeat(size / 5) + "\"";
        SERVICES.answer(Services.TITLES, exchange -> Services.answer(exchange, 200, type, body));

        var answer = ask(true);
        assertThat(answer.headers().firstValue("Content-Encoding").isPresent()).isEqualTo(compressed);
        assertThat(compressed ? unpacked(answer.body()) : new String(answer.body())).isEqualTo(body);
        if (compressed) {
            assertThat(answer.body().length).isLessThan(size / 10);
        }
        assertThat(new String(ask(false).body())).isEqualTo(body);
    }

    private HttpResponse<byte[]> ask(boolean takesGzip) throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            var request = request("GET", BOARD);
            return http.send((takesGzip ? request.header("Accept-Encoding", "gzip") : request).build(), BodyHandlers.ofByteArray());
        }
    }

    private static String unpacked(byte[] body) throws IOException {
        try (var in = new GZIPInputStream(new ByteArrayInputStream(body))) {
            return new String(in.readAllBytes());
        }
    }
}
