package com.engineeringwithspringboot.webhooks.delivery.egress;

import com.engineeringwithspringboot.webhooks.delivery.DeliveryProperties;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.io.DetachedSocketFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * The client that makes webhook attempts. With {@code egress: connect-time} its DNS lookups go through
 * {@link GuardedDnsResolver}; with {@code registration-check} ❌ it trusts whatever the URL resolves to now.
 * The network is the system's DNS and plain sockets unless a bean replaces them (only the system tests do).
 */
@Configuration
class EgressConfig {

    @Bean
    RestClient webhookClient(DeliveryProperties properties, ObjectProvider<DnsResolver> network,
                             ObjectProvider<DetachedSocketFactory> sockets) {
        DnsResolver dns = network.getIfAvailable(() -> SystemDefaultDnsResolver.INSTANCE);
        if (properties.egress() == Egress.CONNECT_TIME) {
            dns = new GuardedDnsResolver(dns, new EgressPolicy(properties.allowedHosts()));
        }
        return OutboundHttp.client(dns, sockets.getIfAvailable(), properties.timeout(), properties.workers());
    }
}
