package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.handler.SimpleUrlHandlerMapping;
import org.springframework.web.servlet.resource.CachingResourceResolver;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

/** The UI's files, its client-side routes, the gateway's own endpoints, and the headers a browser holds it to. */
class UiFilesTest extends EdgeTest {

    @Test
    void aScreensAddressGetsThePage() {
        for (var screen : List.of("/", "/index.html", "/books", "/movements/mv_0123456789abcdefABCDEFgh", "/outside-world")) {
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
        for (var file : List.of("/", "/books", "/assets/test.js")) {
            var now = get(file, null);
            assertThat(now.headers().firstValue("Last-Modified")).as(file).isEmpty();
            var byDate = send(request("GET", file, null).header("If-Modified-Since", "Fri, 01 Jan 2100 00:00:00 GMT"));
            assertThat(byDate.statusCode()).as(file + ", kept with a date").isEqualTo(200);
            assertThat(byDate.body()).as(file).isEqualTo(now.body());
        }
        for (var file : List.of("/", "/books")) {
            var tag = get(file, null).headers().firstValue("ETag").orElse("none");
            assertThat(send(request("GET", file, null).header("If-None-Match", tag)).statusCode()).as(file + ", kept from this build").isEqualTo(304);
            var other = send(request("GET", file, null).header("If-None-Match", "\"another-build\"").header("If-Modified-Since", "Fri, 01 Jan 2100 00:00:00 GMT"));
            assertThat(other.statusCode()).as(file + ", kept from another").isEqualTo(200);
        }
    }

    /** Anyone can make up addresses of screens: a cache of them would grow until the heap is full. */
    @Test
    void addressesOfScreensAreNotRemembered(@Autowired @Qualifier("resourceHandlerMapping") HandlerMapping files) {
        assertThat(get("/movements/mv_madeUp", null).statusCode()).isEqualTo(200);

        for (var ours : List.of("/**", "/assets/**")) {
            var handler = (ResourceHttpRequestHandler) ((SimpleUrlHandlerMapping) files).getHandlerMap().get(ours);
            assertThat(handler.getResourceResolvers()).as(ours).isNotEmpty()
                    .noneMatch(CachingResourceResolver.class::isInstance);
        }
    }

    @Test
    void aFileThatIsNotThereIs404RatherThanAPage() {
        for (var missing : List.of("/assets/old-file.js", "/old-file.txt", "/swagger-ui/old-file", "/internal/old-file")) {
            var response = get(missing, null);
            assertRefused(response, 404, "not-found");
            assertThat(response.body()).as("never repeats what was sent").doesNotContain("old-file");
        }
        var asset = get("/assets/test.js", null);
        assertThat(asset.statusCode()).isEqualTo(200);
        assertThat(asset.headers().allValues("Cache-Control")).containsExactly("max-age=31536000, public, immutable");
    }

    @Test
    void onlyOurOwnScriptsRunAndNobodyMayFrameIt() throws Exception {
        var page = get("/books", null);
        var policy = page.headers().allValues("Content-Security-Policy");
        assertThat(policy).hasSize(1);
        var inline = page.body().substring(page.body().indexOf("<script>") + 8, page.body().indexOf("</script>"));
        var hash = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(inline.getBytes(UTF_8)));
        assertThat(policy.getFirst()).contains("default-src 'self'")
                .contains("script-src 'self' 'sha256-" + hash + "';").contains("frame-ancestors 'none'")
                .contains("object-src 'none'").contains("base-uri 'none'");
        for (var path : List.of("/books", "/api/meta", "/api/wallet", "/api/nothing", "/api//x", "/swagger-ui/index.html")) {
            var headers = get(path, ADA).headers();
            assertThat(headers.allValues("X-Frame-Options")).as(path).containsExactly("DENY");
            assertThat(headers.allValues("X-Content-Type-Options")).as(path).containsExactly("nosniff");
            assertThat(headers.allValues("Referrer-Policy")).as(path).containsExactly("no-referrer");
            assertThat(headers.allValues("Content-Security-Policy")).as(path).isEqualTo(policy);
            assertThat(headers.allValues("X-Trace-Id")).as(path).hasSize(1);
        }
    }

    @Test
    void anAnswerWithSomeonesDataIsNotKeptByCaches() {
        for (var path : List.of("/api/wallet", "/api/switcher/people", "/api/books/ledger", "/api/meta", "/api/nothing")) {
            assertThat(get(path, path.contains("books") ? OPERATOR : ADA).headers().allValues("Cache-Control")).as(path)
                    .containsExactly("no-store");
        }
    }

    @Test
    void theGatewaysOwnEndpoints() {
        assertThat(get("/api/meta", null).body()).contains("\"app\":\"digital-wallet\"", "\"name\":\"Pennywell\"",
                "\"demo\":true", "\"accountSwitcher\":true");
        assertThat(get("/api/system/health", null).body()).contains("\"gateway\":\"UP\"", "\"wallet-service\":",
                "\"funding-service\":", "\"notification-service\":", "\"outside-world\":");
        assertThat(get("/api/docs/gateway", null).body()).contains("\"openapi\":", "/api/meta", "/api/system/health")
                .doesNotContain("/internal", "/actuator");
        assertThat(get("/swagger-ui/index.html", null).statusCode()).isEqualTo(200);
        assertRefused(send(request("POST", "/api/meta", null)), 405, "method-not-allowed");
    }
}
