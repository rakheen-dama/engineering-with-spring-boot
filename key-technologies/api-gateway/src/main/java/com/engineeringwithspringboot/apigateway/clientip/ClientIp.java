package com.engineeringwithspringboot.apigateway.clientip;

import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * Who sent a request that came through a load balancer. The TCP peer is the load balancer, so the client
 * is somewhere in {@code X-Forwarded-For}: each proxy appends the address it saw, and the client can put
 * anything it likes at the front.
 */
final class ClientIp {

    private ClientIp() {
    }

    /** ❌ The first entry: whatever the client wrote there. */
    static Function<ServerRequest, String> leftmostForwardedFor() {
        return request -> {
            var hops = forwardedFor(request);
            return hops.isEmpty() ? peer(request) : hops.getFirst();
        };
    }

    /**
     * ✅ Counted from the right: with {@code trustedProxies} proxies in front of the gateway, the entry
     * the outermost of them appended. Every entry left of it came from the client. The header is read
     * only when the connection comes from one of the proxies ({@code proxyNetworks}): a client that
     * reaches the gateway directly writes every entry itself, so its own address is all that counts.
     */
    static Function<ServerRequest, String> trustedHops(List<String> proxyNetworks, int trustedProxies) {
        var proxies = proxyNetworks.stream().map(Cidr::parse).toList();
        return request -> {
            var peer = peer(request);
            if (proxies.stream().noneMatch(proxy -> proxy.contains(peer))) return peer;
            var hops = forwardedFor(request);
            return hops.size() < trustedProxies ? peer : hops.get(hops.size() - trustedProxies);
        };
    }

    private static List<String> forwardedFor(ServerRequest request) {
        return request.headers().header("X-Forwarded-For").stream()
                .flatMap(value -> Arrays.stream(value.split(",")))
                .map(String::strip)
                .filter(hop -> !hop.isEmpty())
                .toList();
    }

    private static String peer(ServerRequest request) {
        return request.servletRequest().getRemoteAddr();
    }
}
