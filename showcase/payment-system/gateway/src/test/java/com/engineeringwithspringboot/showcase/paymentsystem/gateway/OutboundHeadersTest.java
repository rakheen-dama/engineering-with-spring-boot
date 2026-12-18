package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.function.ServerRequest;

/** The second wall: a request that reached a route without the login it needs is not forwarded. */
class OutboundHeadersTest {

    private final OutboundHeaders headers = new OutboundHeaders(new GatewayProperties(
            Map.of("payment-service", new GatewayProperties.Service("http://x", URI.create("http://x"), "token")), null,
            null, List.of(), "", "", "", ""));

    @ParameterizedTest
    @EnumSource(value = OnBehalfOf.class, mode = EnumSource.Mode.EXCLUDE, names = "NOBODY")
    void aRouteThatNeedsALoginRefusesARequestWithoutOne(OnBehalfOf whose) {
        var request = routed();
        OutboundHeaders.onBehalfOf(whose).apply(request);

        assertThatThrownBy(() -> headers.apply(new HttpHeaders(), request))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("without the login");
    }

    @Test
    void aRouteThatDoesNotSayWhoseRequestsItForwardsFails() {
        assertThatThrownBy(() -> headers.apply(new HttpHeaders(), routed())).isInstanceOf(NullPointerException.class);
    }

    private static ServerRequest routed() {
        var request = new MockHttpServletRequest("GET", "/api/payments");
        request.setAttribute(MvcUtils.GATEWAY_ROUTE_ID_ATTR, "payment-service:dashboard");
        return ServerRequest.create(request, List.of());
    }
}
