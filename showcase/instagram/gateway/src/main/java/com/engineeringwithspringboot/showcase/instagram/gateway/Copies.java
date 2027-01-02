package com.engineeringwithspringboot.showcase.instagram.gateway;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Collections;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;

/**
 * Sends each new connection to one of a service's copies at random. A name with several copies (compose's DNS gives every
 * copy's address) is answered in one order for as long as Java keeps the answer, and a connection goes to the first address
 * that takes it: so every connection went to the same copy, and a second one got nothing.
 */
final class Copies implements DnsResolver {

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        var all = Arrays.asList(SystemDefaultDnsResolver.INSTANCE.resolve(host).clone());
        Collections.shuffle(all);
        return all.toArray(InetAddress[]::new);
    }

    @Override
    public String resolveCanonicalHostname(String host) throws UnknownHostException {
        return SystemDefaultDnsResolver.INSTANCE.resolveCanonicalHostname(host);
    }
}
