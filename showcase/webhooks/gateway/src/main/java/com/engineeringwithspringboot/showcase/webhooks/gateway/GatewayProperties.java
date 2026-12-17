package com.engineeringwithspringboot.showcase.webhooks.gateway;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param services    where each service is
 * @param health      where each service's actuator is (its management port, which no route reaches)
 * @param environment shown in the UI's top bar: {@code local} or {@code k3d}
 * @param jaegerUrl   the trace viewer the UI links trace ids to
 * @param lessonUrl   the lesson module this app is the final version of
 */
@ConfigurationProperties("gateway")
public record GatewayProperties(Services services, Services health, String environment, String jaegerUrl,
                                String lessonUrl) {

    /** @param demoMerchant blank in production: the demo route (/api/demo-merchant) then doesn't exist */
    public record Services(URI orders, URI subscriptions, URI delivery, String demoMerchant) {

        /** The demo merchant's address, or null when there is none. */
        public URI demoMerchantUri() {
            return demoMerchant == null || demoMerchant.isBlank() ? null : URI.create(demoMerchant.trim());
        }
    }
}
