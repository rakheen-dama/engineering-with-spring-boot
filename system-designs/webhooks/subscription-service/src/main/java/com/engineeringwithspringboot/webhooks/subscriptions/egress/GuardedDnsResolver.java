package com.engineeringwithspringboot.webhooks.subscriptions.egress;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.apache.hc.client5.http.DnsResolver;

/**
 * ✅ Episode 10. Checks every address a name resolves to at the moment of connecting, and refuses internal ones.
 * The HTTP client connects to exactly the addresses this returns, so a name that pointed somewhere public when the
 * endpoint was registered and points inside the network now (DNS rebinding) is caught.
 */
public final class GuardedDnsResolver implements DnsResolver {

    /** A refused address. A subclass of UnknownHostException because that is what a DnsResolver may throw. */
    public static final class BlockedAddressException extends UnknownHostException {
        BlockedAddressException(String host, InetAddress address) {
            super("refused: " + host + " resolves to internal address " + address.getHostAddress());
        }
    }

    private final DnsResolver network;
    private final EgressPolicy policy;

    public GuardedDnsResolver(DnsResolver network, EgressPolicy policy) {
        this.network = network;
        this.policy = policy;
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        var addresses = network.resolve(host);
        if (!policy.allowed(host)) {
            for (var address : addresses) {
                if (EgressPolicy.internal(address)) {
                    throw new BlockedAddressException(host, address);
                }
            }
        }
        return addresses;
    }

    @Override
    public String resolveCanonicalHostname(String host) throws UnknownHostException {
        return network.resolveCanonicalHostname(host);
    }
}
