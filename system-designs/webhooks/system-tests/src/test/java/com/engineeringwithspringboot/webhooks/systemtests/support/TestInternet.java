package com.engineeringwithspringboot.webhooks.systemtests.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.io.DetachedSocketFactory;

/**
 * Episode 10's model of the internet, handed to subscription-service and delivery-service as their network. In
 * this JVM every server is on 127.0.0.1, so "public" and "internal" can't be told apart by address. Here names
 * resolve to the addresses they would have in the world (a public documentation range, the cloud metadata address,
 * a private range), and a connection to one of those addresses reaches the local server that stands in for it.
 * The services' egress guard is untouched: it sees exactly the addresses a real resolver would give it.
 */
public final class TestInternet implements DnsResolver, DetachedSocketFactory {

    private final Map<String, InetAddress> names = new ConcurrentHashMap<>();
    private final Map<InetAddress, InetSocketAddress> servers = new ConcurrentHashMap<>();

    /** {@code name} resolves to {@code address} (from now on). */
    public TestInternet name(String name, String address) {
        names.put(name, InetAddress.ofLiteral(address));
        return this;
    }

    /** Connections to {@code address} (any port) reach the local server on {@code port}. */
    public TestInternet server(String address, int port) {
        servers.put(InetAddress.ofLiteral(address), new InetSocketAddress("127.0.0.1", port));
        return this;
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        var address = names.get(host);
        if (address != null) {
            return new InetAddress[] {address};
        }
        try {
            return new InetAddress[] {InetAddress.ofLiteral(host)};
        } catch (IllegalArgumentException e) {
            throw new UnknownHostException(host);
        }
    }

    @Override
    public String resolveCanonicalHostname(String host) {
        return host;
    }

    @Override
    public Socket create(Proxy proxy) {
        return new Socket() {
            @Override
            public void connect(SocketAddress endpoint, int timeout) throws IOException {
                var target = (InetSocketAddress) endpoint;
                super.connect(servers.getOrDefault(target.getAddress(), target), timeout);
            }
        };
    }
}
