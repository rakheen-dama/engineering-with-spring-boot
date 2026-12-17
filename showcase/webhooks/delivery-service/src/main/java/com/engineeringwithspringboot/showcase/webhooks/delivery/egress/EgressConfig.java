package com.engineeringwithspringboot.showcase.webhooks.delivery.egress;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryProperties;
import java.time.Duration;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * The client that makes webhook attempts. Its DNS lookups go through {@link GuardedDnsResolver}: every address a
 * connection is about to use is checked at that moment (lesson episode 10). Each lookup has a time limit
 * ({@link BoundedDnsResolver}): the attempt's timeout starts only once the name is resolved, and an attempt must end
 * well within its lease.
 */
@Configuration
class EgressConfig {

    @Bean
    RestClient webhookClient(DeliveryProperties properties, @Value("${delivery.dns-timeout:2s}") Duration dnsLimit) {
        var dns = new GuardedDnsResolver(new BoundedDnsResolver(SystemDefaultDnsResolver.INSTANCE, dnsLimit),
                new EgressPolicy(properties.egressAllowedHosts()));
        return OutboundHttp.client(dns, properties.timeout(), properties.workers());
    }
}
