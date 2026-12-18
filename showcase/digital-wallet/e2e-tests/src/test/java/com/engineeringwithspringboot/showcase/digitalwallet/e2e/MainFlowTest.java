package com.engineeringwithspringboot.showcase.digitalwallet.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The main flow once, through every service: money comes in, goes across and goes out, people are told, and the books add
 * up. What goes wrong on the way is each service's tests' and the journeys' business (qa/).
 */
class MainFlowTest {

    @Test
    void moneyComesInGoesAcrossAndGoesOut() {
        try (var pennywell = new Pennywell().start()) {
            var nobody = Caller.nobody(pennywell.url());
            await().atMost(Duration.ofMinutes(1)).until(() ->
                    nobody.get("/api/system/health").required("status").asString().equals("UP"));
            var ada = nobody.open("ada", "Ada");
            var ben = nobody.open("ben", "Ben");

            var topUp = ada.post(202, "/api/top-ups", Map.of("paymentMethodId", ada.link("test-card"), "amount", 10_000));
            assertThat(topUp.required("status").asString()).isEqualTo("pending");
            assertThat(ada.balance()).as("not before the network says so").isZero();
            awaitStatus(ada, "/api/top-ups/" + topUp.required("id").asString(), "credited");
            assertThat(ada.balance()).isEqualTo(10_000);

            var paid = ada.post(201, "/api/transfers", Map.of("to", "ben", "amount", 3_000, "note", "dinner"));
            assertThat(paid.required("entries").valueStream().mapToLong(entry -> entry.required("amount").asLong()))
                    .containsExactly(-3_000L, 3_000L);

            var cashOut = ben.post(202, "/api/cash-outs", Map.of("paymentMethodId", ben.link("test-bank"), "amount", 2_000));
            assertThat(ben.balance()).as("held at once").isEqualTo(1_000);
            var ended = awaitStatus(ben, "/api/cash-outs/" + cashOut.required("id").asString(), "paid");
            var last = ended.required("steps").valueStream().toList().getLast();
            assertThat(ben.get("/api/movements/" + last.required("movementId").asString()).at("/movement/kind").asString())
                    .as("its last step names what the ledger wrote").isEqualTo("cash_out_paid");

            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(ben.told()).containsExactly(
                    "Your cash-out of 20.00 has been paid to your bank", "20.00 is on hold for your cash-out",
                    "Ada paid you 30.00 · \"dinner\""));

            var operator = Caller.operator(pennywell.url());
            assertThat(operator.post(200, "/api/books/ledger", Map.of()).required("addsUp").asBoolean()).isTrue();
            var network = operator.post(200, "/api/books/network", Map.of());
            assertThat(network.required("agrees").asBoolean()).as(network.toString()).isTrue();
            assertThat(network.at("/charged/there").asLong()).isEqualTo(10_000);
            assertThat(network.at("/paidOut/there").asLong()).isEqualTo(2_000);
            assertThat(network.required("differences")).isEmpty();
        }
    }

    private static JsonNode awaitStatus(Caller who, String path, String status) {
        return await().atMost(Duration.ofSeconds(20)).until(() -> who.get(path),
                item -> item.required("status").asString().equals(status));
    }
}
