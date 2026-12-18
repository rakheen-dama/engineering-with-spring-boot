package com.engineeringwithspringboot.showcase.dashboard.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Host, Origin and the custom header: which requests pass, and what the others get. */
class RequestGuardTest {

    @ParameterizedTest(name = "{0} Host={1} Origin={2} header={3} -> {4}")
    @CsvSource(nullValues = "-", value = {
            "GET,  127.0.0.1:31000, -,                     -, 200",
            "GET,  localhost:31000, -,                     -, 200",
            "GET,  LOCALHOST:31000, -,                     -, 200",
            "GET,  evil.example:31000, -,                  -, 421",
            "GET,  127.0.0.1:31000.evil.example, -,        -, 421",
            "GET,  127.0.0.1, -,                           -, 421",
            "GET,  -, -,                                   -, 421",
            "POST, 127.0.0.1:31000, http://127.0.0.1:31000, 1, 200",
            "POST, localhost:31000, http://localhost:31000, 1, 200",
            "POST, 127.0.0.1:31000, http://evil.example,   1, 403",
            "POST, 127.0.0.1:31000, http://127.0.0.1:31090, 1, 403",
            "POST, 127.0.0.1:31000, null,                  1, 403",
            "POST, 127.0.0.1:31000, -,                     1, 403",
            "POST, 127.0.0.1:31000, http://127.0.0.1:31000, -, 403",
            "POST, 127.0.0.1:31000, http://127.0.0.1:31000, 0, 403",
            "DELETE, 127.0.0.1:31000, http://evil.example, 1, 403",
            "OPTIONS, 127.0.0.1:31000, http://evil.example, -, 403",
            "POST, evil.example:31000, http://127.0.0.1:31000, 1, 421",
    })
    void matrix(String method, String host, String origin, String header, int expected) throws Exception {
        var request = new MockHttpServletRequest(method, "/api/apps/webhooks/start");
        request.setLocalPort(31000);
        request.removeHeader("Host");
        if (host != null) {
            request.addHeader("Host", host);
        }
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        if (header != null) {
            request.addHeader(RequestGuard.HEADER, header);
        }
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        new RequestGuard().doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(expected);
        assertThat(chain.getRequest() != null).isEqualTo(expected == 200);
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("Content-Security-Policy")).contains("frame-ancestors 'none'");
        if (expected != 200) {
            assertThat(response.getContentType()).startsWith("application/problem+json");
        }
    }

    /**
     * A page elsewhere can make the browser send a GET (an EventSource, an image) to 127.0.0.1:31000 with the right Host,
     * and some GETs start a process (the log tail). Browsers say where a request comes from in Sec-Fetch-Site, and in
     * Origin for CORS-mode requests (EventSource): anything but the dashboard's own page is refused on /api.
     */
    @ParameterizedTest(name = "GET {0} Sec-Fetch-Site={1} Origin={2} -> {3}")
    @CsvSource(nullValues = "-", value = {
            "/api/apps/webhooks/logs/stream, same-origin, http://127.0.0.1:31000, 200",
            "/api/apps/webhooks/logs/stream, -,           -,                      200",
            "/api/apps/webhooks/logs/stream, none,        -,                      200",
            "/api/apps/webhooks/logs/stream, cross-site,  -,                      403",
            "/api/apps/webhooks/logs/stream, same-site,   -,                      403",
            "/api/apps/webhooks/logs/stream, cross-site,  http://evil.example,    403",
            "/api/apps/webhooks/logs/stream, -,           http://evil.example,    403",
            "/api/apps/webhooks/logs/stream, -,           http://127.0.0.1:32000, 403",
            "/api/state,                     same-site,   -,                      403",
            "/api/state,                     -,           http://localhost:31000, 200",
            "/index.html,                    cross-site,  -,                      200",
            "/%61pi/apps/webhooks/logs/stream, cross-site, -,                     403",
            "/%61%70%69/state,               -,           http://evil.example,    403",
            "/%41pi/state,                   cross-site,  -,                      200",
    })
    void getsFromAnotherSiteAreRefusedOnTheApi(String path, String site, String origin, int expected) throws Exception {
        var request = new MockHttpServletRequest("GET", path);
        request.setLocalPort(31000);
        request.removeHeader("Host");
        request.addHeader("Host", "127.0.0.1:31000");
        if (site != null) {
            request.addHeader("Sec-Fetch-Site", site);
        }
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        new RequestGuard().doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(expected);
        assertThat(chain.getRequest() != null).isEqualTo(expected == 200);
    }

    @ParameterizedTest
    @CsvSource({"/api/apps/webhooks/start, true", "/api/apps/../etc/start, false", "/api/apps/./x, false",
            "/api/apps/x;y=1/start, false", "/api/apps/%2e%2e/start, false", "/api/apps/%2E/start, false",
            "/assets/index-abc.js, true"})
    void onlyPlainPathsPass(String path, boolean plain) {
        assertThat(PlainPaths.plain(path)).isEqualTo(plain);
    }
}
