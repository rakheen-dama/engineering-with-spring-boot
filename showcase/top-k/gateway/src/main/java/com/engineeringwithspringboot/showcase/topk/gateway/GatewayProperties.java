package com.engineeringwithspringboot.showcase.topk.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code gateway.*} part of gateway.yaml, which says what each is for.
 *
 * @param services every service that a route leads to, by name; without the demo, the desks aren't among them
 * @param unrouted those that no route leads to, by name: only whether they are ready is asked, at their actuator
 */
@ConfigurationProperties("gateway")
public record GatewayProperties(Map<String, Service> services, Map<String, URI> unrouted, boolean demo, boolean countingRoom,
                                Duration exchangeTimeout, String environment, String jaegerUrl, String lessonUrl) {

    /** A stand-in, not a part of Dueslip. */
    static final String DESKS = "desks";

    public GatewayProperties {
        if (!demo) {
            services = new LinkedHashMap<>(services);
            services.remove(DESKS);
        }
        services.forEach((name, service) -> Secrets.require("the caller token for " + name, service.token()));
        var tokens = services.values().stream().map(Service::token).toList();
        if (Set.copyOf(tokens).size() < tokens.size()) {
            throw new IllegalStateException("two services have the same caller token, so each could call the other as us");
        }
    }

    /**
     * @param url       where its API is
     * @param healthUrl where its actuator is (a port of its own, which no route reaches)
     * @param token     this gateway's caller token there
     */
    public record Service(URI url, URI healthUrl, String token, Duration readTimeout) {

        @Override
        public String toString() {
            return "Service[" + url + "]";
        }
    }
}
