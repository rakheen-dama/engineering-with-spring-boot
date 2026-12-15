package com.engineeringwithspringboot.webhooks.subscriptions.egress;

import com.engineeringwithspringboot.webhooks.subscriptions.SubscriptionProperties;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Episode 10: what a URL must look like to be registered. Both options check the text: http(s), not localhost, not
 * an internal IP literal. That is all {@code registration-check} ❌ does, and a name that resolves inside the network
 * passes it. {@code connect-time} also resolves the name now (a clear error for the merchant) and, more importantly,
 * checks the address again on every connection ({@link GuardedDnsResolver}).
 */
@Component
public class UrlRules {

    private final SubscriptionProperties properties;
    private final EgressPolicy policy;
    private final EgressConfig.Network network;

    UrlRules(SubscriptionProperties properties, EgressPolicy policy, EgressConfig.Network network) {
        this.properties = properties;
        this.policy = policy;
        this.network = network;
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
        if (properties.checkAtConnect()) {
            try {
                for (var address : network.dns().resolve(host)) {
                    if (EgressPolicy.internal(address)) {
                        throw refused(host + " resolves to an internal address");
                    }
                }
            } catch (UnknownHostException e) {
                throw refused(host + " does not resolve");
            }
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
