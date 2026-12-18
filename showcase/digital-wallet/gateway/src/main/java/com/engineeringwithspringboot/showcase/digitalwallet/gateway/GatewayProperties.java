package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param services        every service behind the gateway, by name; one with a blank address isn't there (the stand-in in
 *                        production), and neither are its routes
 * @param accountSwitcher whether the {@code X-Acting-As} header is believed: the stand-in for a sign-in. Off: every call
 *                        that needs a person is 401
 * @param environment     shown in the top bar: {@code local}
 * @param jaegerUrl       the trace viewer the UI links trace ids to
 * @param lessonUrl       the lesson module this app is the final version of
 */
@ConfigurationProperties("gateway")
public record GatewayProperties(Map<String, Service> services, boolean accountSwitcher, String environment,
                                String jaegerUrl, String lessonUrl) {

    public GatewayProperties {
        var tokens = services.values().stream().filter(Service::present).map(Service::token).toList();
        if (Set.copyOf(tokens).size() < tokens.size()) {
            throw new IllegalStateException("two services have the same caller token, so each could call the other as us");
        }
    }

    /**
     * @param url       where its API is
     * @param healthUrl where its actuator is (a port of its own, which no route reaches)
     * @param token     this gateway's caller token there
     */
    public record Service(String url, URI healthUrl, String token) {

        public boolean present() {
            return url != null && !url.isBlank();
        }

        public URI uri() {
            return URI.create(url.trim());
        }

        @Override
        public String toString() {
            return "Service[" + url + "]";
        }
    }

    /** The services that are there. */
    public Map<String, Service> present() {
        var present = new LinkedHashMap<String, Service>();
        services.forEach((name, service) -> {
            if (service.present()) {
                present.put(name, service);
            }
        });
        return present;
    }
}
