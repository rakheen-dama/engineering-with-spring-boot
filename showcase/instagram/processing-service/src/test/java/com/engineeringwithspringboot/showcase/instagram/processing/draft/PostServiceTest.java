package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.StepTasks.Told;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Away;
import com.sun.net.httpserver.HttpServer;
import io.temporal.failure.ApplicationFailure;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.util.unit.DataSize;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** What post-service's answers mean for the uploaded file (contracts/drafts.md, "Ready" and "Refusing"): removed by mistake, it is gone for good. */
class PostServiceTest {

    private static final Media MEDIA = new Media(2, 2, "data:image/webp;base64,AAAA", List.of(), null);

    private HttpServer server;
    private PostService post;
    private volatile int status;
    private volatile String body = "";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().add("Content-Type", status < 400 ? "application/json" : "application/problem+json");
                var bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        post = new PostService(RestClient.builder(), JsonMapper.builder().build(), new ProcessingProperties(null, null,
                new ProcessingProperties.Peer(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "test-token-at-post-service"), null,
                new ProcessingProperties.Limits(DataSize.ofMegabytes(8), DataSize.ofMegabytes(200), Duration.ofSeconds(90)), null));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void answers(int status, String body) {
        this.status = status;
        this.body = body.replace('\'', '"');
    }

    @ParameterizedTest
    @CsvSource({"refused, true", "discarded, true", "posted, false", "something-new, false"})
    void aClosedDraft(String draftStatus, boolean unwanted) {
        answers(409, "{'status':409,'code':'draft-closed','draftStatus':'" + draftStatus + "'}");
        assertThat(post.ready("x", MEDIA)).isEqualTo(new Told(null, "draft-closed", unwanted));
        assertThat(post.refused("x", true, Reason.DAMAGED)).isEqualTo(new Told(null, "draft-closed", unwanted));
    }

    @Test
    void aClosedDraftThatDoesntSayHow() {
        answers(409, "{'status':409,'code':'draft-closed'}");
        assertThat(post.ready("x", MEDIA).unwanted()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"409, draft-not-uploaded", "409, something-new", "409, ''", "404, ''", "400, invalid-request", "401, caller-unknown", "403, caller-not-allowed"})
    void anyOtherAnswerFailsTheRunAndClosesNothing(int status, String code) {
        answers(status, code.isEmpty() ? "" : "{'code':'" + code + "','draftStatus':'uploading'}");
        for (var call : List.<Runnable>of(() -> post.mayIStart("x", "run"), () -> post.ready("x", MEDIA), () -> post.refused("x", true, Reason.DAMAGED))) {
            assertThatThrownBy(call::run).isInstanceOfSatisfying(ApplicationFailure.class, e -> assertThat(e.isNonRetryable()).isTrue());
        }
    }

    @Test
    void aDraftThatIsntThere() {
        answers(404, "{'code':'not-found'}");
        assertThat(post.ready("x", MEDIA)).isEqualTo(new Told(null, "not-found", true));
    }

    @Test
    void aPostAlsoWhenItWasThereBefore() {
        answers(200, "{'postId':'the-post','created':false}");
        assertThat(post.ready("x", MEDIA)).isEqualTo(new Told("the-post", null, false));
    }

    @Test
    void anOutage() {
        answers(503, "{'code':'busy'}");
        assertThatThrownBy(() -> post.ready("x", MEDIA)).isInstanceOf(Away.class);
    }
}
