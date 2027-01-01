package com.engineeringwithspringboot.showcase.youtube.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.handler.SimpleUrlHandlerMapping;
import org.springframework.web.servlet.resource.CachingResourceResolver;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

/** The UI's files, its client-side routes, the gateway's own endpoints, and the headers a browser holds it to. */
@TestPropertySource(properties = {"UPLOAD_BASE_URL=https://upload.example", "WATCH_BASE_URL=https://watch.example:8443/clips/"})
class UiFilesTest extends EdgeTest {

    @Test
    void aScreensAddressGetsThePage() {
        for (var screen : List.of("/", "/index.html", "/upload", "/clips/" + CLIP, "/bench/" + CLIP)) {
            var page = get(screen, null);
            assertThat(page.statusCode()).as(screen).isEqualTo(200);
            assertThat(page.body()).as(screen).contains("<div id=\"root\">");
            assertThat(page.headers().firstValue("Content-Type")).hasValueSatisfying(
                    type -> assertThat(type).startsWith("text/html"));
            assertThat(page.headers().allValues("Cache-Control")).as(screen).containsExactly("no-cache");
        }
    }

    /**
     * In the image every file has the same date, whatever the build: a browser that is told "not modified" by it keeps the page of
     * the build before, even after a reload. What is in the file decides.
     */
    @Test
    void aFileFromAnotherBuildIsNotTakenForThisOne() {
        for (var file : List.of("/", "/upload", "/assets/test.js")) {
            var now = get(file, null);
            assertThat(now.headers().firstValue("Last-Modified")).as(file).isEmpty();
            var byDate = send(request("GET", file, null).header("If-Modified-Since", "Fri, 01 Jan 2100 00:00:00 GMT"));
            assertThat(byDate.statusCode()).as(file + ", kept with a date").isEqualTo(200);
            assertThat(byDate.body()).as(file).isEqualTo(now.body());
        }
        for (var file : List.of("/", "/upload")) {
            var tag = get(file, null).headers().firstValue("ETag").orElse("none");
            assertThat(send(request("GET", file, null).header("If-None-Match", tag)).statusCode()).as(file + ", kept from this build").isEqualTo(304);
            var other = send(request("GET", file, null).header("If-None-Match", "\"another-build\"").header("If-Modified-Since", "Fri, 01 Jan 2100 00:00:00 GMT"));
            assertThat(other.statusCode()).as(file + ", kept from another").isEqualTo(200);
        }
    }

    /** Anyone can make up addresses of screens: a cache of them would grow until the heap is full. */
    @Test
    void addressesOfScreensAreNotRemembered(@Autowired @Qualifier("resourceHandlerMapping") HandlerMapping files) {
        assertThat(get("/clips/made-up", null).statusCode()).isEqualTo(200);

        for (var ours : List.of("/**", "/assets/**")) {
            var handler = (ResourceHttpRequestHandler) ((SimpleUrlHandlerMapping) files).getHandlerMap().get(ours);
            assertThat(handler.getResourceResolvers()).as(ours).isNotEmpty()
                    .noneMatch(CachingResourceResolver.class::isInstance);
        }
    }

    @Test
    void aFileThatIsNotThereIs404RatherThanAPage() {
        for (var missing : List.of("/assets/old-file.js", "/assets/old-file", "/old-file.txt", "/swagger-ui/old-file",
                "/internal/old-file")) {
            var response = get(missing, null);
            assertRefused(response, 404, "not-found");
            assertThat(response.body()).as("never repeats what was sent").doesNotContain("old-file");
            assertThat(response.headers().firstValue("Cache-Control").orElse("")).as(missing).doesNotContain("immutable");
        }
        var asset = get("/assets/test.js", null);
        assertThat(asset.statusCode()).isEqualTo(200);
        assertThat(asset.headers().allValues("Cache-Control")).containsExactly("max-age=31536000, public, immutable");
    }

    /**
     * Its own scripts, the upload door and the edge, and nothing else. hls.js gives the video element a blob: address; its
     * module build starts no worker.
     */
    @Test
    void thePageMayDoWhatItNeedsAndNoMore() throws Exception {
        var page = get("/clips/" + CLIP, null);
        var inline = page.body().substring(page.body().indexOf("<script>") + 8, page.body().indexOf("</script>"));
        var hash = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(inline.getBytes(UTF_8)));

        assertThat(page.headers().allValues("Content-Security-Policy")).singleElement().asString().isEqualTo(
                "default-src 'self'; script-src 'self' 'sha256-" + hash + "'; style-src 'self' 'unsafe-inline'; "
                        + "img-src 'self' data: https://watch.example:8443; media-src 'self' blob:; "
                        + "connect-src 'self' https://upload.example https://watch.example:8443; "
                        + "object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'");
    }

    @Test
    void everyAnswerHasThePolicy() {
        var policy = get("/", null).headers().allValues("Content-Security-Policy");
        SERVICES.answer(Services.VIDEO, exchange -> {
            exchange.getResponseHeaders().add("X-Trace-Id", "theirs");
            exchange.getResponseHeaders().add("X-Content-Type-Options", "nosniff");
            exchange.getResponseHeaders().add("X-Frame-Options", "SAMEORIGIN");
            exchange.getResponseHeaders().add("Content-Security-Policy", "default-src *");
            exchange.getResponseHeaders().add("Cache-Control", "public, max-age=60");
            Services.json(exchange, 200, "{}");
        });
        for (var path : List.of("/clips/x", "/api/meta", "/api/shelf", "/api/nothing", "/api//x", "/swagger-ui/index.html")) {
            var headers = get(path, MARA).headers();
            assertThat(headers.allValues("X-Frame-Options")).as(path).containsExactly("DENY");
            assertThat(headers.allValues("X-Content-Type-Options")).as(path).containsExactly("nosniff");
            assertThat(headers.allValues("Referrer-Policy")).as(path).containsExactly("no-referrer");
            assertThat(headers.allValues("Content-Security-Policy")).as(path).isEqualTo(policy);
            assertThat(headers.allValues("X-Trace-Id")).as(path).singleElement().asString().matches("[0-9a-f]{32}");
            if (path.startsWith("/api/")) {
                assertThat(headers.allValues("Cache-Control")).as(path).containsExactly("no-store");
            }
        }
    }

    @Test
    void theGatewaysOwnEndpoints() {
        assertThat(get("/api/meta", null).body()).isEqualTo("{\"app\":\"youtube\",\"name\":\"Benchreel\","
                + "\"environment\":\"local\",\"jaegerUrl\":\"http://localhost:31130\","
                + "\"temporalUrl\":\"http://localhost:31127/namespaces/default/workflows\","
                + "\"lessonUrl\":\"https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/system-designs/youtube\","
                + "\"apiDocs\":\"/swagger-ui.html\",\"people\":true}");
        assertThat(get("/api/docs/gateway", null).body()).contains("\"openapi\":", "/api/meta", "/api/system/health")
                .doesNotContain("/internal", "/actuator", "/storage-events");
        assertThat(get("/swagger-ui/index.html", null).statusCode()).isEqualTo(200);
        assertThat(get("/api/docs/gateway/swagger-config", null).body()).contains("/api/docs/video-service",
                "/api/docs/processing-service", "/api/docs/gateway");
        assertRefused(send(request("POST", "/api/meta", null)), 405, "method-not-allowed");
    }
}
