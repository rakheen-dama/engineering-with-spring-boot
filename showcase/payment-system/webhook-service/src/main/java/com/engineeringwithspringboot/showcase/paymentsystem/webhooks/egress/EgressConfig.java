package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.egress;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksProperties;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class EgressConfig {

    /** Names as the network resolves them, within a time limit. */
    @Bean
    DnsResolver networkDns(WebhooksProperties properties) {
        return new BoundedDnsResolver(SystemDefaultDnsResolver.INSTANCE, properties.dnsTimeout());
    }

    @Bean
    EgressPolicy egressPolicy(WebhooksProperties properties) {
        return new EgressPolicy(properties.allowedHosts());
    }
}
