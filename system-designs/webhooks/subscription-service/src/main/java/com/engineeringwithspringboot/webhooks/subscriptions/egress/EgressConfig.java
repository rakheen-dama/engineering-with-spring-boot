package com.engineeringwithspringboot.webhooks.subscriptions.egress;

import com.engineeringwithspringboot.webhooks.subscriptions.SubscriptionProperties;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.io.DetachedSocketFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * How this service reaches customer URLs. The network is the system's DNS and plain sockets unless a bean replaces
 * them: none does in the application; the system tests do (their model of the internet, episode 10).
 */
@Configuration
class EgressConfig {

    @Bean
    EgressPolicy egressPolicy(SubscriptionProperties properties) {
        return new EgressPolicy(properties.allowedHosts());
    }

    /** What names resolve to on this network. */
    @Bean
    Network network(ObjectProvider<DnsResolver> dns) {
        return new Network(dns.getIfAvailable(() -> SystemDefaultDnsResolver.INSTANCE));
    }

    @Bean
    RestClient handshakeClient(SubscriptionProperties properties, Network network, EgressPolicy policy,
                               ObjectProvider<DetachedSocketFactory> sockets) {
        DnsResolver dns = properties.checkAtConnect() ? new GuardedDnsResolver(network.dns(), policy) : network.dns();
        return OutboundHttp.client(dns, sockets.getIfAvailable(), properties.handshakeTimeout(), 4);
    }

    /** The network's resolver, wrapped so that it is not itself a DnsResolver bean. */
    public record Network(DnsResolver dns) {
    }
}
