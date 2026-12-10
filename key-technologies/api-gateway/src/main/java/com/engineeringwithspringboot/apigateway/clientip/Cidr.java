package com.engineeringwithspringboot.apigateway.clientip;

import java.net.InetAddress;
import java.net.UnknownHostException;

/** An address range such as {@code 10.77.0.128/25}. */
record Cidr(byte[] network, int prefix) {

    static Cidr parse(String cidr) {
        var parts = cidr.split("/");
        if (parts.length != 2) throw new IllegalArgumentException("not a CIDR range: " + cidr);
        var network = address(parts[0]).getAddress();
        var prefix = Integer.parseInt(parts[1]);
        // A prefix outside the address width would skip every bit comparison and match everyone.
        if (prefix < 0 || prefix > network.length * 8) throw new IllegalArgumentException("bad prefix in " + cidr);
        return new Cidr(network, prefix);
    }

    boolean contains(String ip) {
        var bytes = address(ip).getAddress();
        if (bytes.length != network.length) return false;
        for (int bit = 0; bit < prefix; bit++) {
            int mask = 0x80 >>> (bit % 8);
            if ((bytes[bit / 8] & mask) != (network[bit / 8] & mask)) return false;
        }
        return true;
    }

    /** Parses a literal address only: never a DNS lookup. */
    private static InetAddress address(String ip) {
        try {
            // IPv4 is digits and dots; IPv6 has colons. Anything else could be a host name.
            if (!ip.matches("[0-9.]+") && !(ip.contains(":") && ip.matches("[0-9a-fA-F:.]+"))) {
                throw new IllegalArgumentException("not an IP address: " + ip);
            }
            return InetAddress.getByName(ip);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("not an IP address: " + ip, e);
        }
    }
}
