package com.engineeringwithspringboot.showcase.youtube.gateway;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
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
        var headers = new OutboundHeaders(properties(Map.of("video-service", service("token"))));
        var request = new MockHttpServletRequest("GET", "/api/shelf");
        request.setAttribute(MvcUtils.GATEWAY_ROUTE_ID_ATTR, "video-service:new");
        request.addHeader("X-User-Id", "mara");

        assertThatThrownBy(() -> headers.apply(new HttpHeaders(), ServerRequest.create(request, List.of())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("without asking who is calling");
    }

    /** One secret per callee, or either service could call the other as the gateway. */
    @Test
    void twoServicesMayNotHaveTheSameToken() {
        assertThatThrownBy(() -> properties(Map.of("video-service", service("same"), "processing-service", service("same"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("same caller token")
                .hasMessageNotContaining("\"same\"");
    }

    private static GatewayProperties.Service service(String token) {
        return new GatewayProperties.Service(URI.create("http://x"), URI.create("http://x"), token);
    }

    private static GatewayProperties properties(Map<String, GatewayProperties.Service> services) {
        return new GatewayProperties(services, true, "", "", "", "", URI.create("http://up"), URI.create("http://watch"));
    }
}
