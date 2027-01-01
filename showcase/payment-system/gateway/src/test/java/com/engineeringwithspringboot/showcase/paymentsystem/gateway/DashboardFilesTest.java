package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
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

/** The dashboard's files, its client-side routes, and the headers a browser holds it to. */
class DashboardFilesTest extends EdgeTest {

    @Test
    void aScreensAddressGetsTheDashboard() {
        for (var screen : List.of("/", "/index.html", "/payments", "/payments/pi_0123456789abcdefABCDEFgh",
                "/reconciliation")) {
            var page = get(screen);
            assertThat(page.statusCode()).as(screen).isEqualTo(200);
            assertThat(page.body()).as(screen).contains("<div id=\"root\">");
            assertThat(page.headers().firstValue("Content-Type")).hasValueSatisfying(
                    type -> assertThat(type).startsWith("text/html"));
            assertThat(page.headers().firstValue("Cache-Control")).as(screen).hasValue("no-cache");
        }
    }

    /**
     * In the image every file has the same date, whatever the build: a browser that is told "not modified" by it keeps the page of
     * the build before, even after a reload. What is in the file decides.
     */
    @Test
    void aFileFromAnotherBuildIsNotTakenForThisOne() {
        for (var file : List.of("/", "/payments", "/assets/test.js")) {
            var now = get(file);
            assertThat(now.headers().firstValue("Last-Modified")).as(file).isEmpty();
            var byDate = send(kept(file).header("If-Modified-Since", "Fri, 01 Jan 2100 00:00:00 GMT"));
            assertThat(byDate.statusCode()).as(file + ", kept with a date").isEqualTo(200);
            assertThat(byDate.body()).as(file).isEqualTo(now.body());
        }
        for (var file : List.of("/", "/payments")) {
            var tag = get(file).headers().firstValue("ETag").orElse("none");
            assertThat(send(kept(file).header("If-None-Match", tag)).statusCode()).as(file + ", kept from this build").isEqualTo(304);
            var other = send(kept(file).header("If-None-Match", "\"another-build\"").header("If-Modified-Since", "Fri, 01 Jan 2100 00:00:00 GMT"));
            assertThat(other.statusCode()).as(file + ", kept from another").isEqualTo(200);
        }
    }

    private HttpRequest.Builder kept(String file) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + file));
    }

    /** Anyone can make up addresses of screens: a cache of them would grow until the heap is full. */
    @Test
    void addressesOfScreensAreNotRemembered(@Autowired @Qualifier("resourceHandlerMapping") HandlerMapping files) {
        assertThat(get("/payments/pi_madeUp").statusCode()).isEqualTo(200);

        var screens = (ResourceHttpRequestHandler) ((SimpleUrlHandlerMapping) files).getHandlerMap().get("/**");
        assertThat(screens.getResourceResolvers()).isNotEmpty().noneMatch(CachingResourceResolver.class::isInstance);
    }

    @Test
    void aFileThatIsNotThereIs404RatherThanAPage() {
        for (var missing : List.of("/assets/old.js", "/robots.txt", "/internal/signing-keys/pk_a",
                "/swagger-ui/nothing")) {
            assertRefused(get(missing), 404, "not-found");
        }
        assertThat(get("/actuator/health").statusCode()).isEqualTo(404);
        var asset = get("/assets/test.js");
        assertThat(asset.statusCode()).isEqualTo(200);
        assertThat(asset.headers().firstValue("Cache-Control")).hasValue("max-age=31536000, public, immutable");
    }

    @Test
    void onlyOurOwnScriptsRunAndNobodyMayFrameIt() throws Exception {
        var page = get("/payments");
        var policy = page.headers().allValues("Content-Security-Policy");
        assertThat(policy).hasSize(1);
        var inline = page.body().substring(page.body().indexOf("<script>") + 8, page.body().indexOf("</script>"));
        var hash = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(inline.getBytes(UTF_8)));
        assertThat(policy.getFirst()).contains("default-src 'self'")
                .contains("script-src 'self' 'sha256-" + hash + "';").contains("frame-ancestors 'none'")
                .contains("object-src 'none'").contains("base-uri 'none'");
        for (var path : List.of("/payments", "/api/meta", "/api/payments", "/swagger-ui/index.html")) {
            var headers = get(path).headers();
            assertThat(headers.allValues("X-Frame-Options")).as(path).containsExactly("DENY");
            assertThat(headers.allValues("X-Content-Type-Options")).as(path).containsExactly("nosniff");
            assertThat(headers.allValues("Referrer-Policy")).as(path).containsExactly("no-referrer");
            assertThat(headers.allValues("Content-Security-Policy")).as(path).isEqualTo(policy);
        }
    }

    /** contracts/card-fields.md: a second policy of ours would keep the shop's page from showing the frame. */
    @Test
    void theCardFieldsKeepTheirOwnHeadersAndGetNoneOfOurs() {
        SERVICES.answer("card-vault", exchange -> {
            exchange.getResponseHeaders().add("Content-Security-Policy", "default-src 'none'; frame-ancestors http://shop");
            exchange.getResponseHeaders().add("Cache-Control", "no-store");
            Services.json(exchange, 200, "{}");
        });
        for (var path : List.of("/v1/elements/card.html?pk=a&parent=b", "/v1/elements/key")) {
            var headers = get(path).headers();
            assertThat(headers.allValues("Content-Security-Policy"))
                    .containsExactly("default-src 'none'; frame-ancestors http://shop");
            assertThat(headers.allValues("Cache-Control")).containsExactly("no-store");
            for (var ours : List.of("X-Frame-Options", "Referrer-Policy", "X-Content-Type-Options", "Pragma", "Expires")) {
                assertThat(headers.allValues(ours)).as(ours).isEmpty();
            }
            assertThat(headers.firstValue("X-Trace-Id")).isPresent();
        }
    }

    @Test
    void anAnswerWithSomeonesDataIsNotKeptByCaches() {
        var demo = Browser.signedIn(port, "demo");
        assertThat(demo.get("/api/payments").headers().firstValue("Cache-Control")).hasValueSatisfying(
                value -> assertThat(value).contains("no-store"));
        assertThat(send(Signed.get("/v1/balance")).headers().firstValue("Cache-Control")).hasValueSatisfying(
                value -> assertThat(value).contains("no-store"));
    }

    @Test
    void metaHealthAndDocsNeedNoSignIn() {
        assertThat(get("/api/meta").body()).contains("\"demo\":true", "\"demoShopUrl\":\"http://127.0.0.1:31140\"",
                "\"name\":\"Copperbell\"");
        assertThat(get("/api/system/health").body()).contains("\"gateway\":\"UP\"").contains("\"demo-shop\":");
        assertThat(get("/api/docs/gateway").body()).contains("\"openapi\":").contains("/api/session");
        assertThat(get("/swagger-ui/index.html").statusCode()).isEqualTo(200);
        assertRefused(Browser.signedIn(port, "demo").send("POST", "/api/meta", "{}"), 405, "method-not-allowed");
    }

    private java.net.http.HttpResponse<String> get(String path) {
        return new Browser(port).get(path);
    }
}
