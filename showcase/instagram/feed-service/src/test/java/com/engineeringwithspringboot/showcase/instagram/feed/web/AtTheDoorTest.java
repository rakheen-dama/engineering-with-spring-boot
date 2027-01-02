package com.engineeringwithspringboot.showcase.instagram.feed.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.feed.support.Api;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Contracts;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/** Who gets in, before anything else is looked at (contracts/README.md). Nothing behind the service is there. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=feed-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false", "LOG_FORMAT=", "DYNAMODB_URL=http://127.0.0.1:1", "SQS_URL=http://127.0.0.1:1",
        "GATEWAY_TO_FEED_TOKEN=test-token-gateway",
        "FEED_TO_POST_TOKEN=test-token-at-post-service",
        "FEED_TO_FOLLOW_TOKEN=test-token-at-follow-service"})
@Import(AtTheDoorTest.AnyRead.Reads.class)
class AtTheDoorTest {

    @LocalServerPort
    int port;
    private Api api;

    @BeforeEach
    void connect() {
        api = new Api(port);
    }

    @Test
    void nobodyWithoutATokenAndNobodyWhereTheyDontBelong() {
        isProblem(api.send("GET", null, "ana", "/api/anything", null), 401, "caller-unknown");
        isProblem(api.send("GET", "not-a-token-of-anybody", "ana", "/api/anything", null), 401, "caller-unknown");
        isProblem(api.get("ana", "/internal/anything"), 403, "caller-not-allowed");
        isProblem(api.get("ana", "/actuator/health"), 403, "caller-not-allowed");
        isProblem(api.get("ana", "/api/anything"), 404, "not-found");
    }

    @Test
    void onlyPlainPaths() {
        isProblem(api.get("ana", "/api/../internal/x"), 400, "path-not-plain");
        isProblem(api.get("ana", "/api/;x=1/internal"), 400, "path-not-plain");
        isProblem(api.get("ana", "/api/%2e%2e/internal"), 400, "path-not-plain");
        isProblem(api.get("ana", "/api/a%2fb"), 400, "invalid-request");
    }

    @Test
    void onlySmallBodies() {
        isProblem(api.post("ana", "/api/anything", "\"" + "x".repeat(16 * 1024) + "\""), 413, "body-too-large");
    }

    /** Gap 6: 503 and not 500, and within the 4 s that the contract gives it. */
    @Test
    void withoutItsDatabaseItSaysSo() {
        var began = System.nanoTime();
        var reply = api.get("ana", "/api/test/read");
        isProblem(reply, 503, "database-unavailable");
        assertThat(reply.headers().firstValue("Retry-After")).contains("1");
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(4));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AnyRead {

        @RestController
        static class Reads {

            private final DynamoDbClient dynamoDb;

            Reads(DynamoDbClient dynamoDb) {
                this.dynamoDb = dynamoDb;
            }

            @GetMapping("/api/test/read")
            int read() {
                return dynamoDb.listTables().tableNames().size();
            }
        }
    }

    @Test
    void theDocsSayWhatTheContractSays() {
        var docs = api.get(null, "/v3/api-docs").body();
        assertThat(docs.get("paths").propertyNames()).contains("/api/feed", "/api/feed/newest", "/api/posts/{postId}/copies")
                .noneMatch(path -> path.startsWith("/internal"));
        for (var schema : List.of("Feed", "Newest", "Post")) {
            var ours = docs.at("/components/schemas/" + schema);
            var contracts = Contracts.schema("public-api", schema);
            assertThat(ours.get("properties").propertyNames()).as(schema).containsExactlyInAnyOrderElementsOf(contracts.get("properties").propertyNames());
            assertThat(ours.get("required").valueStream().map(f -> f.asString())).as(schema)
                    .containsExactlyInAnyOrderElementsOf(contracts.get("required").valueStream().map(f -> f.asString()).toList());
        }
    }

    private static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
    }
}
