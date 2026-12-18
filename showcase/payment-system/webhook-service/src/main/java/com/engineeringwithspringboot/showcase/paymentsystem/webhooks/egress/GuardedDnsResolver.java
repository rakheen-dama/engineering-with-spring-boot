package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.egress;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import org.apache.hc.client5.http.DnsResolver;

/**
 * Checks every address a name resolves to at the moment of connecting, and refuses internal ones.
 * The HTTP client connects to exactly the addresses this returns, so a name that pointed somewhere public when the
 * endpoint was registered and points inside the network now (DNS rebinding) is caught.
 */
public final class GuardedDnsResolver implements DnsResolver {

    /** A refused address. A subclass of UnknownHostException because that is what a DnsResolver may throw. */
    public static final class BlockedAddressException extends UnknownHostException {
        BlockedAddressException(String host) {
            super("refused: " + host + " resolves to an internal address");   // which one stays on this side
        }
    }

    private final DnsResolver network;
    private final EgressPolicy policy;

    public GuardedDnsResolver(DnsResolver network, EgressPolicy policy) {
        this.network = network;
        this.policy = policy;
    }

    /** What the HTTP client asks before it connects. */
    @Override
    public List<InetSocketAddress> resolve(String host, int port) throws UnknownHostException {
        var addresses = policy.allowed(host, port) ? network.resolve(host) : resolve(host);
        return Arrays.stream(addresses).map(address -> new InetSocketAddress(address, port)).toList();
    }

    /** Without a port nothing is exempt. */
    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        var addresses = network.resolve(host);
        for (var address : addresses) {
            if (EgressPolicy.internal(address)) {
                throw new BlockedAddressException(host);
            }
        }
        return addresses;
    }

    @Override
    public String resolveCanonicalHostname(String host) throws UnknownHostException {
        return network.resolveCanonicalHostname(host);
    }
}
