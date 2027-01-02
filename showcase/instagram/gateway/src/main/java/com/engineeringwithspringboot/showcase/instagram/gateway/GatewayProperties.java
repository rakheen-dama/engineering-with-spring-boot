package com.engineeringwithspringboot.showcase.instagram.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param services        those a route leads to, by name
 * @param health          every container of ours behind the gateway, by name, and where its actuator is
 * @param demoPeople      whether the {@code X-Acting-As} header is believed: the stand-in for a sign-in. Off: every call that
 *                        needs somebody is 401
 * @param exchangeTimeout the most an exchange with a service may take ({@link ExchangeDeadline})
 * @param uploadBaseUrl   the upload door, as the browser reaches it: the page's policy lets its script talk to it
 * @param mediaBaseUrl    the edge, as the browser reaches it: the same, and its photos and videos are shown
 * @param environment     shown in the top bar: {@code local}
 * @param jaegerUrl       the trace viewer the UI links trace ids to
 * @param temporalUrl     where Temporal's UI shows runs: the UI adds a run's workflow id
 * @param lessonUrl       the lesson module this app is the final version of
 */
@ConfigurationProperties("gateway")
public record GatewayProperties(Map<String, Service> services, Map<String, URI> health, boolean demoPeople, Duration exchangeTimeout,
                                URI uploadBaseUrl, URI mediaBaseUrl, String environment, String jaegerUrl, String temporalUrl,
                                String lessonUrl) {

    public GatewayProperties {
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
     * @param url   where its API is
     * @param token this gateway's caller token there
     */
    public record Service(URI url, String token) {

        @Override
        public String toString() {
            return "Service[" + url + "]";
        }
    }
}
