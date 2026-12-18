package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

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
        var service = new GatewayProperties.Service("http://x", URI.create("http://x"), "token");
        var headers = new OutboundHeaders(new GatewayProperties(Map.of("wallet-service", service), true, "", "", ""));
        var request = new MockHttpServletRequest("GET", "/api/wallet");
        request.setAttribute(MvcUtils.GATEWAY_ROUTE_ID_ATTR, "wallet-service:new");
        request.addHeader("X-User-Id", "operator");

        assertThatThrownBy(() -> headers.apply(new HttpHeaders(), ServerRequest.create(request, List.of())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("without asking who is calling");
    }
}
