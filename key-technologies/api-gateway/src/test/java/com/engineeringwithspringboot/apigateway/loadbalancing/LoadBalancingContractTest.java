package com.engineeringwithspringboot.apigateway.loadbalancing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;

/**
 * Episode 7: three inventory instances behind the gateway's load balancer. The proof is the requests each
 * instance received, the statuses clients got, and the instance list the load balancer itself reports.
 */
public abstract class LoadBalancingContractTest extends GatewayContractTest {

    /** Long enough for several health checks (every 200 ms in tests). */
    static final Duration SETTLE = Duration.ofSeconds(3);

    @Autowired LoadBalancerClientFactory loadBalancers;

    protected abstract String serviceId();

    /** The instances the load balancer would pick from right now. */
    List<String> instancesInRotation() {
        var supplier = loadBalancers.getInstance(serviceId(), ServiceInstanceListSupplier.class);
        List<ServiceInstance> instances = supplier.get().blockFirst(Duration.ofSeconds(5));
        return instances == null ? List.of() : instances.stream().map(ServiceInstance::getInstanceId).sorted().toList();
    }

    /**
     * Polls the load balancer's own view until it shows {@code expected}, or gives up after SETTLE. Giving up
     * is not a failure here: the assertions that follow say what clients got.
     */
    void waitForRotation(List<String> expected) {
        try {
            await().atMost(SETTLE).pollInterval(Duration.ofMillis(50)).until(() -> instancesInRotation().equals(expected));
        } catch (ConditionTimeoutException stillDifferent) {
            // a fixed list never changes
        }
    }

    @BeforeEach
    void allInstancesUp() {
        Inventory.INSTANCES.forEach(name -> backend(name).start());
        waitForRotation(Inventory.INSTANCES);
    }

    @AfterEach
    void restartInstances() {
        Inventory.INSTANCES.forEach(name -> backend(name).start());
    }

    List<Integer> getMany(int count) {
        var statuses = new ArrayList<Integer>();
        for (int i = 0; i < count; i++) statuses.add(gateway().get("/inventory/sku-" + i).status());
        return statuses;
    }

    /**
     * Every instance gets a share. Not exactly a third: the health-checked list is published again every
     * interval, in the order the checks answered, and the round robin walks whichever list is current, so a
     * burst can come out 11/10/9 (seen in CI). The fixed list does give exact thirds.
     */
    @Test
    void requestsAreSpreadOverEveryInstance() {
        var statuses = getMany(30);

        assertThat(statuses).containsOnly(200);
        assertThat(Inventory.INSTANCES).allSatisfy(name -> assertThat(backend(name).received().size())
                .as("requests %s received out of 30", name).isBetween(5, 15));
    }

    @Test
    void aDeadInstanceStopsCostingClientsErrors() {
        backend("inventory-3").stop();
        waitForRotation(List.of("inventory-1", "inventory-2"));

        var statuses = getMany(30);

        assertThat(statuses)
                .as("statuses after inventory-3 died (the load balancer's rotation: %s)", instancesInRotation())
                .containsOnly(200);
        assertThat(backend("inventory-1").received()).as("requests inventory-1 received out of 30").isNotEmpty();
        assertThat(backend("inventory-2").received()).as("requests inventory-2 received out of 30").isNotEmpty();
        assertThat(backend("inventory-1").received().size() + backend("inventory-2").received().size()).isEqualTo(30);
    }
}
