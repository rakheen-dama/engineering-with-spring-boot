package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** What a client may not say in the gateway's name, and where a desk's pass goes. */
class OutboundHeadersTest extends EdgeTest {

    @Test
    void aPassGoesWithTheLoansAndNowhereElse() {
        for (var request : List.of(request("POST", LOANS), request("GET", BOARD), request("GET", DEMO), request("GET", "/api/counting"),
                request("GET", "/api/docs/loan-ingest"))) {
            SERVICES.reset();
            assertThat(send(request.header("Authorization", PASS).header("Cookie", "a=b").header("X-Caller-Token", "guessed")
                    .header("Idempotency-Key", "k-1")).statusCode()).isEqualTo(200);

            var forwarded = SERVICES.onlyOne();
            assertThat(forwarded.headers().get("Authorization")).as(forwarded.target())
                    .isEqualTo(forwarded.target().equals(LOANS) ? List.of(PASS) : null);
            assertThat(forwarded.headers().get("Cookie")).isNull();
            assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly(token(forwarded.service()));
            assertThat(forwarded.headers().get("Idempotency-Key")).containsExactly("k-1");
        }
    }
}
