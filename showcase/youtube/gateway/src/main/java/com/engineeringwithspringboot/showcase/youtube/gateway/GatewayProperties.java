package com.engineeringwithspringboot.showcase.youtube.gateway;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param services      every service behind the gateway, by name
 * @param people        whether the {@code X-Acting-As} header is believed: the stand-in for a sign-in. Off: every call that
 *                      needs somebody is 401
 * @param environment   shown in the top bar: {@code local}
 * @param jaegerUrl     the trace viewer the UI links trace ids to
 * @param temporalUrl   where Temporal's UI shows runs: the UI adds a run's workflow id
 * @param lessonUrl     the lesson module this app is the final version of
 * @param uploadBaseUrl the upload door, as the browser reaches it: the page's policy lets its script talk to it
 * @param watchBaseUrl  the edge, as the browser reaches it: the same, and its stills are shown
 */
@ConfigurationProperties("gateway")
public record GatewayProperties(Map<String, Service> services, boolean people, String environment, String jaegerUrl,
                                String temporalUrl, String lessonUrl, String uploadBaseUrl, String watchBaseUrl) {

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
