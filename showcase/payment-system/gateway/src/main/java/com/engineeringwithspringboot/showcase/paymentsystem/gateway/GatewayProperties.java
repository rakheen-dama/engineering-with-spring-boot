package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param services          every service behind the gateway, by name; one with a blank address isn't there (the two
 *                          stand-ins in production), and neither are its routes
 * @param signatureWindow   how far a signed request's timestamp may be from this clock
 * @param credentials       lookups of merchants' signing keys at payment-service
 * @param users             the dashboard's accounts
 * @param demoShopPublicUrl the demo shop as the browser reaches it, for the dashboard's link; blank: no link
 * @param environment       shown in the top bar: {@code local}
 * @param jaegerUrl         the trace viewer the UI links trace ids to
 * @param lessonUrl         the lesson module this app is the final version of
 */
@ConfigurationProperties("gateway")
public record GatewayProperties(Map<String, Service> services, Duration signatureWindow, Credentials credentials,
                                List<User> users, String demoShopPublicUrl, String environment, String jaegerUrl,
                                String lessonUrl) {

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
    }

    /** One call with {@code timeout} and one retry; an answer is reused for {@code cacheTtl}. */
    public record Credentials(Duration timeout, Duration cacheTtl) {
    }

    /** {@code merchantId} and {@code merchantName} are blank for an operator. */
    public record User(String username, String password, Role role, String merchantId, String merchantName) {

        public enum Role { MERCHANT, OPERATOR }

        @Override
        public String toString() {
            return "User[" + username + ", " + role + "]";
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
