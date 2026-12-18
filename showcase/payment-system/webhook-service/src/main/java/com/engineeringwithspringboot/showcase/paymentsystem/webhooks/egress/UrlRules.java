package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.egress;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.support.InvalidInput;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.support.Refused;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.apache.hc.client5.http.DnsResolver;
import org.springframework.stereotype.Component;

/**
 * What a URL must be to be registered. Its form is the request's business (400): http or https, a host, no user info,
 * no fragment. Where it leads is ours (422): a host that resolves to public addresses now. That second check is a clear
 * answer for the merchant, not the protection, because a name can point elsewhere a minute later:
 * {@link GuardedDnsResolver} checks again on every connection.
 */
@Component
public class UrlRules {

    private static final String FIELD = "url";

    private final EgressPolicy policy;
    private final DnsResolver network;

    UrlRules(EgressPolicy policy, DnsResolver network) {
        this.policy = policy;
        this.network = network;
    }

    public void check(String url) {
        var uri = read(url);
        checkAddress(uri.getHost(), uri.getPort() >= 0 ? uri.getPort()
                : uri.getScheme().equalsIgnoreCase("https") ? 443 : 80);
    }

    private static URI read(String url) {
        if (!StandardCharsets.US_ASCII.newEncoder().canEncode(url)) {
            throw new InvalidInput(FIELD, "must be ASCII (percent-encode the path, punycode the host)");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new InvalidInput(FIELD, "must be a URL");
        }
        var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new InvalidInput(FIELD, "must start with http:// or https://");
        }
        if (uri.getRawUserInfo() != null) {
            throw new InvalidInput(FIELD, "must not contain a user name or password");
        }
        if (uri.getHost() == null || uri.getPort() > 65535) {
            throw new InvalidInput(FIELD, "must have a valid host and port");
        }
        if (uri.getRawFragment() != null) {
            throw new InvalidInput(FIELD, "must not contain a fragment (#)");
        }
        return uri;
    }

    private void checkAddress(String host, int port) {
        if (policy.allowed(host, port)) {
            return;
        }
        try {
            for (var address : network.resolve(host)) {
                if (EgressPolicy.internal(address)) {
                    throw refused("the host isn't a public address");
                }
            }
        } catch (BoundedDnsResolver.LookupTimedOut e) {
            throw refused("the host didn't resolve in time");
        } catch (UnknownHostException e) {
            throw refused("the host doesn't resolve");
        }
    }

    private static Refused refused(String reason) {
        return new Refused(Refused.Code.WEBHOOK_URL_REFUSED, "webhooks can't be sent to this URL: " + reason);
    }
}
