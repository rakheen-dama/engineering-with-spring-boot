package com.engineeringwithspringboot.showcase.webhooks.subscriptions.egress;

import com.engineeringwithspringboot.showcase.webhooks.subscriptions.SubscriptionProperties;
import java.time.Duration;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * How this service reaches merchant URLs: the system's DNS with a time limit on every lookup, every answer checked by
 * the egress guard.
 */
@Configuration
class EgressConfig {

    @Bean
    EgressPolicy egressPolicy(SubscriptionProperties properties) {
        return new EgressPolicy(properties.egressAllowedHosts());
    }

    @Bean
    DnsResolver networkDns(@Value("${subscriptions.dns-timeout:2s}") Duration limit) {
        return new BoundedDnsResolver(SystemDefaultDnsResolver.INSTANCE, limit);
    }

    @Bean
    RestClient handshakeClient(SubscriptionProperties properties, DnsResolver networkDns, EgressPolicy policy) {
        return OutboundHttp.client(new GuardedDnsResolver(networkDns, policy), properties.handshakeTimeout(), 4);
    }
}
