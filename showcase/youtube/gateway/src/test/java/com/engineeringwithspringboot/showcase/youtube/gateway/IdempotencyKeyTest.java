package com.engineeringwithspringboot.showcase.youtube.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Opening an upload can be repeated only if video-service hears the page's key. */
class IdempotencyKeyTest extends EdgeTest {

    private static final String KEY = "0b0f3d8e-6a53-4a39-9a53-0c8f1c9d2b7e";

    @Test
    void reachesVideoServiceUnchanged() {
        SERVICES.answer(Services.VIDEO, exchange -> Services.json(exchange, 201, "{}"));

        assertThat(send(request("POST", "/api/uploads", MARA).header("Idempotency-Key", KEY)).statusCode()).isEqualTo(201);

        assertThat(SERVICES.received).singleElement()
                .satisfies(request -> assertThat(request.headers().get("Idempotency-Key")).containsExactly(KEY));
    }
}
