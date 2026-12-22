package com.engineeringwithspringboot.showcase.strava.gateway;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.function.ServerRequest;

/** The second wall: a new route that doesn't say who may use it forwards nothing. */
class OutboundHeadersTest {

    @Test
    void aRouteThatDidNotAskWhoIsCallingFails() {
        var headers = new OutboundHeaders(properties(Map.of("activity-service", service("token-activity-service"))));
        var request = new MockHttpServletRequest("GET", "/api/feed");
        request.setAttribute(MvcUtils.GATEWAY_ROUTE_ID_ATTR, "activity-service:new");
        request.addHeader("X-Athlete-Id", "ada");

        assertThatThrownBy(() -> headers.apply(new HttpHeaders(), ServerRequest.create(request, List.of())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("without asking who is calling");
    }

    /** One secret per callee, or either service could call the other as the gateway. */
    @Test
    void twoServicesMayNotHaveTheSameToken() {
        assertThatThrownBy(() -> properties(Map.of("activity-service", service("the-same-for-both"), "live-service", service("the-same-for-both"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("same caller token")
                .hasMessageNotContaining("the-same-for-both");
    }

    private static GatewayProperties.Service service(String token) {
        return new GatewayProperties.Service(URI.create("http://x"), URI.create("http://x"), token);
    }

    private static GatewayProperties properties(Map<String, GatewayProperties.Service> services) {
        return new GatewayProperties(services, true, Duration.ofSeconds(30), "", "", "");
    }
}
