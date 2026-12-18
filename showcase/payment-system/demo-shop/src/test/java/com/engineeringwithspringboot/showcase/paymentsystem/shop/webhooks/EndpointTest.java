package com.engineeringwithspringboot.showcase.paymentsystem.shop.webhooks;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.ShopProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.ShopTest;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.copperbell.Copperbell;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/** What a restarted shop does about the endpoint it has stored. */
class EndpointTest extends ShopTest {

    @Autowired
    Copperbell copperbell;

    @Autowired
    ShopProperties properties;

    @Autowired
    JsonMapper json;

    @Test
    void keepsAnEndpointThatIsStillThereAndReplacesADeletedOne() {
        var before = new Endpoint(jdbc, copperbell, properties, json).id().orElseThrow();

        new Endpoint(jdbc, copperbell, properties, json).register();
        assertThat(COPPERBELL.endpoints).containsOnlyKeys(before);

        COPPERBELL.endpoints.clear();
        var restarted = new Endpoint(jdbc, copperbell, properties, json);
        restarted.register();
        assertThat(restarted.id()).isPresent().get().isNotEqualTo(before);
        assertThat(COPPERBELL.endpoints).containsOnlyKeys(restarted.id().orElseThrow());
    }
}
