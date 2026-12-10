package com.engineeringwithspringboot.apigateway.clientip;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apigateway.GatewayClient;
import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import com.engineeringwithspringboot.apigateway.support.Edge;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 4: the admin API answers the office network only, and the gateway sits behind nginx. The proof is
 * what the admin backend received: nothing from outside the office, whatever headers the client sends.
 */
public abstract class ClientIpContractTest extends GatewayContractTest {

    GatewayClient throughLoadBalancer() {
        return new GatewayClient(Edge.loadBalancer(List.of(port)), strategy());
    }

    @Test
    void aWorkstationInTheOfficeReachesTheAdminApi() {
        var status = Edge.getFromOffice(port, "/admin/stats?strategy=" + strategy());

        assertThat(status).isEqualTo(200);
        assertThat(backend("admin").received()).hasSize(1);
    }

    @Test
    void aClientOutsideTheOfficeIsRefused() {
        var response = throughLoadBalancer().get("/admin/stats");

        assertThat(backend("admin").received()).isEmpty();
        assertThat(response.status()).isEqualTo(403);
    }

    @Test
    void aClientOutsideTheOfficeCannotClaimAnOfficeAddress() {
        var response = throughLoadBalancer().get("/admin/stats", "X-Forwarded-For", Edge.officeAddressNobodyHas());

        assertThat(backend("admin").received())
                .as("requests the admin backend received from outside the office (the gateway said: %s %s)",
                        response.status(), response.body())
                .isEmpty();
        assertThat(response.status()).isEqualTo(403);
    }
}
