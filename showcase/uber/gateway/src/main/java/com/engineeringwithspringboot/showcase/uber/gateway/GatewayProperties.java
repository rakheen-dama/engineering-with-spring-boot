package com.engineeringwithspringboot.showcase.uber.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param services        every service behind the gateway, by name
 * @param unrouted        those that no route leads to, by name: only whether they are ready is asked, at their actuator
 * @param demo            whether the {@code X-Acting-As} header is believed (the stand-in for a sign-in), and the city's
 *                        buttons are there. Off: every call that needs somebody is 401
 * @param exchangeTimeout the most an exchange with a service may take ({@link ExchangeDeadline})
 * @param environment     shown in the top bar: {@code local}
 * @param jaegerUrl       the trace viewer the UI links trace ids to
 * @param temporalUrl     Temporal's UI, where the page links a search to
 * @param lessonUrl       the lesson module this app is the final version of
 */
@ConfigurationProperties("gateway")
public record GatewayProperties(Map<String, Service> services, Map<String, URI> unrouted, boolean demo, Duration exchangeTimeout,
                                String environment, String jaegerUrl, String temporalUrl, String lessonUrl) {

    /** A stand-in, not a part of Kerbline: routed only with the demo on. */
    static final String CITY = "city";

    public GatewayProperties {
        if (!demo) {
            services = new LinkedHashMap<>(services);
            services.remove(CITY);
        }
        services.forEach((name, service) -> {
            var token = service.token();
            if (token == null || token.length() < 16 || token.contains("${")) {      // a variable that isn't set stays as it is written
                throw new IllegalStateException(name + " needs a caller token of at least 16 characters");
            }
        });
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
    public record Service(URI url, URI healthUrl, String token) {

        @Override
        public String toString() {
            return "Service[" + url + "]";
        }
    }
}
