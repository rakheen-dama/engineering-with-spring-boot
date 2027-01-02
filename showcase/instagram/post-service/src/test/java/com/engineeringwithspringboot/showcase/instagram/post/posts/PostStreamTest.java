package com.engineeringwithspringboot.showcase.instagram.post.posts;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.sun.net.httpserver.HttpServer;
import com.engineeringwithspringboot.showcase.instagram.post.support.Contract;
import com.engineeringwithspringboot.showcase.instagram.post.support.Dynamo;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import com.engineeringwithspringboot.showcase.instagram.post.support.Queues;
import com.engineeringwithspringboot.showcase.instagram.post.support.StorageServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import software.amazon.awssdk.services.sqs.model.Message;
import tools.jackson.databind.json.JsonMapper;

/** A new post reaches feed-service's queue, and its trace goes on there; what leaves for Jaeger opens nothing. */
@DirtiesContext
@TestPropertySource(properties = "POST_ACCESS_KEY=posttraced")
class PostStreamTest extends PostTest {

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
    void eachPostIsAnnouncedOnceAndKeepsItsTrace() {
        Queues.take(QUEUE);
        var first = ben.post();
        var second = ben.post();
        var all = new ArrayList<Message>();
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            all.addAll(Queues.take(QUEUE));
            return bodies(all).containsAll(List.of(first, second));
        });
        assertThat(bodies(all)).containsExactlyInAnyOrder(first, second);
        var schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(Contract.read("schemas/post-created.schema.json"), InputFormat.JSON);
        assertThat(all).allSatisfy(message -> {
            assertThat(schema.validate(message.body(), InputFormat.JSON)).isEmpty();
            assertThat(message.body()).contains("\"authorId\":\"" + ben.id() + "\"");
            assertThat(message.messageAttributes().get("traceparent").stringValue()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[13]");
        });
        assertThat(Dynamo.rows(dynamoDb, "posts")).extracting(row -> row.get("traceparent").s())
                .containsExactlyInAnyOrderElementsOf(all.stream().map(m -> m.messageAttributes().get("traceparent").stringValue()).toList());
    }

    @Test
    void whatIsTraced() {
        var draft = ben.sent();
        var uploadId = row(draft).get("upload_id").s();
        assertThat(api.send("GET", PROCESSING, null, "/internal/drafts/waiting", null).status()).isEqualTo(200);
        ben.get(draft);
        await("the last request's span").atMost(Duration.ofSeconds(30)).until(() -> RECEIVED.indexOf("http get /api/drafts/{draftId}") >= 0);
        assertThat(RECEIVED).contains("/api/drafts/{draftId}/addresses");
        assertThat(RECEIVED.toString().toLowerCase()).doesNotContain("/internal/drafts/waiting", "task ", "x-amz", "uploadid",
                uploadId.toLowerCase(), StorageServer.SECRET);
    }

    private static List<String> bodies(List<Message> messages) {
        return messages.stream().map(m -> JsonMapper.shared().readTree(m.body()).required("postId").asString()).toList();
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
