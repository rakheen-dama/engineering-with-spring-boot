package com.engineeringwithspringboot.paymentsystem.webhooks;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import org.springframework.stereotype.Component;

/**
 * Endpoint URLs are merchant input: http(s) only, and only public addresses unless the host is allowed by name
 * (the merchant stand-in). Checked at registration and before each delivery. A name that resolves differently
 * between the check and the connection (DNS rebinding) is out of scope here; system-designs/webhooks episode 10
 * checks the address the connection actually uses.
 */
@Component
class Egress {

    static class Refused extends RuntimeException {
        Refused(String message) {
            super(message, null, false, false);
        }
    }

    private final WebhooksProperties properties;

    Egress(WebhooksProperties properties) {
        this.properties = properties;
    }

    URI check(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new Refused("not a URL");
        }
        if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme()) || uri.getHost() == null) {
            throw new Refused("http(s) URLs only");
        }
        var port = uri.getPort() == -1 ? ("https".equals(uri.getScheme()) ? 443 : 80) : uri.getPort();
        if (properties.allowedHosts() != null && properties.allowedHosts().contains(uri.getHost() + ":" + port)) {
            return uri;
        }
        try {
            for (var address : InetAddress.getAllByName(uri.getHost())) {
                if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                        || address.isAnyLocalAddress() || (address.getAddress()[0] & 0xfe) == 0xfc) {
                    throw new Refused("private address");
                }
            }
        } catch (UnknownHostException e) {
            throw new Refused("unknown host");
        }
        return uri;
    }
}
