package com.engineeringwithspringboot.apigateway.clientip;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * Episode 4, without the network: what {@code trustedHops} resolves for a request that came through nginx
 * and for one that reached the gateway directly. (In the contract tests both arrive from loopback, so only
 * this test can tell them apart.)
 */
class ClientIpTest {

    static final List<String> PROXIES = List.of("127.0.0.1/32");

    static ServerRequest request(String peer, String forwardedFor) {
        var servlet = new MockHttpServletRequest("GET", "/admin/stats");
        servlet.setRemoteAddr(peer);
        if (forwardedFor != null) servlet.addHeader("X-Forwarded-For", forwardedFor);
        return ServerRequest.create(servlet, List.of());
    }

    @Test
    void throughTheProxyTheEntryItAppendedIsTheClient() {
        var resolved = ClientIp.trustedHops(PROXIES, 1).apply(request("127.0.0.1", "10.77.0.200, 198.51.100.7"));

        assertThat(resolved).isEqualTo("198.51.100.7");
    }

    @Test
    void aDirectConnectionIsJudgedByItsOwnAddressWhateverItsHeadersSay() {
        var resolved = ClientIp.trustedHops(PROXIES, 1).apply(request("198.51.100.7", "10.77.0.200"));

        assertThat(resolved).isEqualTo("198.51.100.7");
    }

    @Test
    void aProxiedRequestWithoutTheHeaderIsThePeer() {
        assertThat(ClientIp.trustedHops(PROXIES, 1).apply(request("127.0.0.1", null))).isEqualTo("127.0.0.1");
    }
}
