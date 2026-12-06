package com.engineeringwithspringboot.multistep.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.multistep.MultiStepIntegrationTest;
import com.engineeringwithspringboot.multistep.order.OrderRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/** The order body as the API documents it: only sku, quantity and amount are required. */
@MultiStepIntegrationTest
class OrderRequestJsonTest {

    @Autowired
    JsonMapper json;   // the app's own mapper (Jackson 3, Spring Boot's settings)

    @Test
    void optionalFieldsCanBeLeftOut() {
        var request = json.readValue("""
                {"sku":"mug","quantity":1,"amountCents":4999}
                """, OrderRequest.class);

        assertThat(request).isEqualTo(new OrderRequest("mug", 1, 4999, false, OrderRequest.GUEST));
    }

    @Test
    void everyFieldCanBeGiven() {
        var request = json.readValue("""
                {"sku":"mug","quantity":2,"amountCents":4999,"pickRequired":true,"customerId":"ada"}
                """, OrderRequest.class);

        assertThat(request).isEqualTo(new OrderRequest("mug", 2, 4999, true, "ada"));
    }
}
