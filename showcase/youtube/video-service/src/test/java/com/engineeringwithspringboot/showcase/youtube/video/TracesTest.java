package com.engineeringwithspringboot.showcase.youtube.video;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.youtube.video.support.Contract;
import com.engineeringwithspringboot.showcase.youtube.video.support.StorageServer;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** What leaves for Jaeger: what people asked for, without the jobs, and without an address that opens anything. */
@DirtiesContext
class TracesTest extends WholeTest {

    private static final StringBuffer RECEIVED = new StringBuffer();       // protobuf has its texts as they are
    private static final HttpServer JAEGER = jaeger();

    @DynamicPropertySource
    static void traced(DynamicPropertyRegistry registry) {
        registry.add("management.tracing.export.enabled", () -> "true");
        registry.add("TRACING_SAMPLING", () -> "1.0");
        registry.add("OTLP_TRACES_ENDPOINT", () -> "http://127.0.0.1:" + JAEGER.getAddress().getPort() + "/v1/traces");
    }

    @AfterAll
    static void stop() {
        JAEGER.stop(0);
    }

    @Test
    void requestsAreTracedJobsAndSecretsAreNot() {
        var clip = clips.ready("mara");
        var watch = api.get("ines", "/api/clips/" + clip + "/watch").text("playlistUrl");
        jdbc.sql("UPDATE clips SET status = 'discarded', upload_id = NULL WHERE status IN ('opening', 'unfinished')").update();
        var upload = UUID.fromString(api.post("mara", "/api/uploads", "{\"title\":\"a\",\"summary\":\"\",\"sizeBytes\":1,"
                + "\"fingerprint\":\"" + "0".repeat(64) + "\"}").text("clipId"));
        var address = api.post("mara", "/api/uploads/" + upload + "/addresses",
                "{\"fingerprint\":\"" + "0".repeat(64) + "\",\"parts\":[1]}");
        Contract.fits("post", "/api/uploads/{id}/addresses", address);
        var uploadId = jdbc.sql("SELECT upload_id FROM clips WHERE id = ?").param(upload).query(String.class).single();
        assertThat(api.internal("GET", "/internal/clips/waiting", null).status()).as("processing-service's question, every 30 s").isEqualTo(200);
        // The flusher asks Redis for the time every 5 s. Two rounds, then what was asked for last must be here.
        long rounds = timesAsked();
        await("two flushes").atMost(Duration.ofSeconds(30)).until(() -> timesAsked() >= rounds + 2);
        api.get("ines", "/api/benches/kiln-lane/clips");
        await("the last request's span").atMost(Duration.ofSeconds(30)).until(() -> RECEIVED.indexOf("/api/benches/{bench}/clips") >= 0);

        assertThat(RECEIVED).contains("/api/clips/{id}/watch", "hget");
        assertThat(RECEIVED.toString().toLowerCase()).doesNotContain("zrangebyscore", "ping", "task ", "/internal/clips/waiting")
                .doesNotContain("x-amz", "uploadid", watch.split("/")[4].toLowerCase(), uploadId.toLowerCase(),
                        StorageServer.SECRET, StorageServer.EDGE_SECRET);
    }

    private long timesAsked() {
        return redis().commands().info("commandstats").lines().filter(line -> line.startsWith("cmdstat_zrangebyscore:"))
                .mapToLong(line -> Long.parseLong(line.replaceAll("^\\w+:calls=(\\d+),.*", "$1"))).findFirst().orElse(0);
    }

    private static HttpServer jaeger() {
        try {
            var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/v1/traces", exchange -> {
                var body = exchange.getRequestBody().readAllBytes();
                if ("gzip".equals(exchange.getRequestHeaders().getFirst("Content-Encoding"))) {
                    body = new GZIPInputStream(new ByteArrayInputStream(body)).readAllBytes();
                }
                RECEIVED.append(new String(body, ISO_8859_1));
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
