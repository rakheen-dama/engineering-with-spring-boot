package com.engineeringwithspringboot.apigateway.sharedcache;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apigateway.GatewayClient;
import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import com.engineeringwithspringboot.apigateway.support.Edge;
import com.engineeringwithspringboot.apigateway.support.GatewayFleet;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Episode 9: {@value GatewayFleet#SIZE} gateways behind nginx (round robin), all caching the catalog. The
 * proof is how many reads reached the catalog service, the price each gateway serves after a change, and
 * {@code X-Cache} (what each gateway says it did).
 */
public abstract class SharedCacheContractTest extends GatewayContractTest {

    @Autowired ApplicationContext context;

    final String item = "/catalog/items/" + UUID.randomUUID();

    GatewayClient throughLoadBalancer() {
        return new GatewayClient(Edge.loadBalancer(GatewayFleet.ports(context, port)), strategy());
    }

    @Test
    void aPopularItemIsFetchedOnceHoweverManyGatewaysServeIt() {
        var lb = throughLoadBalancer();
        var cacheResults = new ArrayList<String>();
        for (int i = 0; i < 30; i++) cacheResults.add(lb.get(item).header("X-Cache"));

        assertThat(backend("catalog").received())
                .as("reads that reached the catalog service (X-Cache per request: %s)", cacheResults)
                .hasSize(1);
    }

    @Test
    void aPriceChangeReachesEveryGateway() {
        var lb = throughLoadBalancer();
        for (int i = 0; i < GatewayFleet.SIZE; i++) assertThat(lb.get(item).body()).contains("\"priceCents\":1999");

        assertThat(lb.put(item, "2499").status()).isEqualTo(204);   // one gateway handles the write

        var bodies = new ArrayList<String>();
        for (int i = 0; i < GatewayFleet.SIZE; i++) bodies.add(lb.get(item).body());   // one read per gateway
        assertThat(bodies).as("what each gateway served after the price change").allSatisfy(
                body -> assertThat(body).contains("\"priceCents\":2499"));
    }
}
