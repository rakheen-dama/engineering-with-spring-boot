package com.engineeringwithspringboot.webhooks.delivery.subscriptions;

import com.engineeringwithspringboot.webhooks.delivery.DeliveryProperties;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * ❌ Episode 3. Asks subscription-service, for every event, who subscribed. Always current, and fast enough; but
 * deliveries now depend on the control plane being up. When it is down every lookup fails after its timeout, the
 * Kafka consumer retries the same event in place, and no webhook goes out until it comes back.
 */
@Component
@ConditionalOnProperty(name = "delivery.subscriptions", havingValue = "sync-lookup")
class SyncLookup implements SubscriptionLookup {

    private final RestClient http;

    SyncLookup(DeliveryProperties properties) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(properties.lookupTimeout());
        requests.setReadTimeout(properties.lookupTimeout());
        this.http = RestClient.builder().baseUrl(properties.subscriptionServiceUrl()).requestFactory(requests).build();
    }

    @Override
    public List<Endpoint> subscribers(String accountId, String eventType) {
        return http.get().uri("/internal/subscriptions?accountId={a}&eventType={t}", accountId, eventType)
                .retrieve().body(new ParameterizedTypeReference<List<Endpoint>>() { });
    }

    @Override
    public Optional<Endpoint> endpoint(UUID id) {
        try {
            return Optional.ofNullable(http.get().uri("/internal/endpoints/{id}", id).retrieve().body(Endpoint.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }
}
