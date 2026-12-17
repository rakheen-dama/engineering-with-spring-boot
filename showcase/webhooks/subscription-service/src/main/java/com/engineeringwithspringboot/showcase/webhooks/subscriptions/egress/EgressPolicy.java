package com.engineeringwithspringboot.showcase.webhooks.subscriptions.egress;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which addresses a webhook may never reach (lesson episode 10). A merchant chooses the URL, and this service makes the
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

    /** Hosts exempt from every check (only the demo merchant, on the platform's own network in this demo). */
    public boolean allowed(String host) {
        return allowedHosts.contains(host.toLowerCase(Locale.ROOT));
    }

    /**
     * IPv4: loopback, private, link-local (169.254.169.254: cloud metadata), CGNAT, protocol assignments,
     * benchmarking, reserved, multicast, unspecified. IPv6: everything outside global unicast (2000::/3), which takes
     * in loopback, link-local, unique-local, IPv4-mapped, -compatible and -translated, and NAT64 (64:ff9b::/96 and
     * 64:ff9b:1::/48); inside it, Teredo and documentation (2001::/32, 2001:db8::/32), and 6to4 (2002::/16) judged
     * by the IPv4 address it carries. ({@code ::ffff:a.b.c.d} usually arrives as an IPv4 address: Java parses it so.)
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
        if ((b[0] & 0xe0) != 0x20) {
            return true;                                          // not 2000::/3
        }
        if (b[0] == 0x20 && b[1] == 0x01 && (b[2] == 0 && b[3] == 0 || b[2] == 0x0d && (b[3] & 0xff) == 0xb8)) {
            return true;                                          // 2001::/32 Teredo, 2001:db8::/32 documentation
        }
        if (b[0] == 0x20 && b[1] == 0x02) {                       // 2002::/16, 6to4: the IPv4 address in bytes 2-5
            try {
                return internal(InetAddress.getByAddress(Arrays.copyOfRange(b, 2, 6)));
            } catch (UnknownHostException e) {
                return true;
            }
        }
        return false;
    }
}
