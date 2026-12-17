package com.engineeringwithspringboot.showcase.webhooks.subscriptions.egress;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import org.apache.hc.client5.http.DnsResolver;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a URL must look like to be registered: http(s), not localhost, not an internal IP literal, and a name that
 * resolves to public addresses now (a clear error for the merchant). This is not the protection: a name can point
 * elsewhere later (DNS rebinding), so {@link GuardedDnsResolver} checks the address again on every connection
 * (lesson episode 10).
 */
@Component
public class UrlRules {

    private final EgressPolicy policy;
    private final DnsResolver network;
    private final ObservationRegistry observations;

    UrlRules(EgressPolicy policy, DnsResolver networkDns, ObservationRegistry observations) {
        this.policy = policy;
        this.network = networkDns;
        this.observations = observations;
    }

    public void check(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw refused("not a URL");
        }
        var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null) {
            throw refused("only http and https URLs with a host");
        }
        var host = uri.getHost();
        if (policy.allowed(host)) {
            return;
        }
        if (host.equalsIgnoreCase("localhost") || host.toLowerCase(Locale.ROOT).endsWith(".localhost")) {
            throw refused("localhost is not reachable from here");
        }
        var literal = literal(host);
        if (literal != null && EgressPolicy.internal(literal)) {
            throw refused(host + " is an internal address");
        }
        for (var address : resolve(host)) {
            if (EgressPolicy.internal(address)) {
                throw refused(host + " resolves to an internal address");
            }
        }
    }

    /** The lookup, in its own span: it is the one step here that waits on something outside the service. */
    private InetAddress[] resolve(String host) {
        var observation = Observation.createNotStarted("webhook.url.resolve", observations)
                .contextualName("resolve " + host).start();
        try {
            return network.resolve(host);
        } catch (BoundedDnsResolver.LookupTimedOut e) {
            observation.error(e);
            throw refused(host + " did not resolve in time");
        } catch (UnknownHostException e) {
            observation.error(e);
            throw refused(host + " does not resolve");
        } finally {
            observation.stop();
        }
    }

    private static InetAddress literal(String host) {
        try {
            return InetAddress.ofLiteral(host.startsWith("[") ? host.substring(1, host.length() - 1) : host);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static ResponseStatusException refused(String reason) {
        return new ResponseStatusException(HttpStatusCode.valueOf(422), reason);
    }
}
