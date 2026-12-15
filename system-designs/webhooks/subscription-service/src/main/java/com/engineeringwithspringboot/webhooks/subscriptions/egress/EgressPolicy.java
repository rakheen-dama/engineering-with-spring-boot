package com.engineeringwithspringboot.webhooks.subscriptions.egress;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Episode 10: which addresses a webhook may never reach. A customer chooses the URL, and this service makes the
 * request from inside the provider's network, so an address on that network (or the cloud metadata service) would
 * turn a webhook into a request forgery (SSRF; Standard Webhooks, OWASP API7:2023).
 * The ranges follow OWASP's SSRF prevention cheat sheet. A production system would rather send every webhook
 * through an egress proxy that enforces this (Stripe's Smokescreen) on a subnet that can't reach internal services.
 */
public final class EgressPolicy {

    private final Set<String> allowedHosts;

    public EgressPolicy(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts == null ? Set.of()
                : allowedHosts.stream().map(h -> h.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    /** Hosts exempt from every check (the demo's stand-in customer on the compose network). */
    public boolean allowed(String host) {
        return allowedHosts.contains(host.toLowerCase(Locale.ROOT));
    }

    /**
     * Loopback, private, link-local (169.254.169.254: cloud metadata), CGNAT, benchmarking, reserved, unique-local,
     * multicast, unspecified; and IPv6 addresses that carry an IPv4 one (IPv4-compatible, NAT64, 6to4), judged by it.
     * ({@code ::ffff:a.b.c.d} needs no rule: Java parses it as the IPv4 address.)
     */
    public static boolean internal(InetAddress address) {
        if (address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isAnyLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        var b = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = b[0] & 0xff, second = b[1] & 0xff;
            return first == 0                                     // 0.0.0.0/8
                    || first == 100 && second >= 64 && second <= 127   // 100.64.0.0/10, carrier-grade NAT
                    || first == 192 && second == 0 && (b[2] & 0xff) == 0   // 192.0.0.0/24, protocol assignments
                    || first == 198 && (second == 18 || second == 19)      // 198.18.0.0/15, benchmarking
                    || first >= 240;                                       // 240.0.0.0/4, reserved
        }
        if (address instanceof Inet6Address) {
            if ((b[0] & 0xfe) == 0xfc) {                          // fc00::/7, unique local
                return true;
            }
            var embedded = embeddedIpv4(b);
            return embedded != null && internal(embedded);
        }
        return false;
    }

    /** The IPv4 address inside ::a.b.c.d (IPv4-compatible), 64:ff9b::/96 (NAT64) or 2002::/16 (6to4), if any. */
    private static InetAddress embeddedIpv4(byte[] b) {
        boolean compatible = true;
        for (int i = 0; i < 12; i++) {
            compatible &= b[i] == 0;
        }
        boolean nat64 = b[0] == 0 && b[1] == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b;
        for (int i = 4; nat64 && i < 12; i++) {
            nat64 = b[i] == 0;
        }
        int from = compatible || nat64 ? 12 : b[0] == 0x20 && b[1] == 0x02 ? 2 : -1;
        if (from < 0) {
            return null;
        }
        try {
            return InetAddress.getByAddress(java.util.Arrays.copyOfRange(b, from, from + 4));
        } catch (java.net.UnknownHostException e) {
            return null;
        }
    }
}
