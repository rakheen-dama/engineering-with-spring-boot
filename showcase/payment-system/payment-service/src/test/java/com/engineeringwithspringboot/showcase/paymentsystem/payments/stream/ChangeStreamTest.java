package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Postgres;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.VaultStub;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Payments don't need Kafka Connect, except for the first saved position of the very first start. */
class ChangeStreamTest {

    private static final VaultStub VAULT = new VaultStub();
    private static final String NO_TOPICS = "--PAYMENTS_CREATE_TOPICS=false";

    @Test
    void onlyTheVeryFirstStartWaitsForTheChangeStream() throws Exception {
        var database = Postgres.newDatabase("first_start");
        try (var connect = new ConnectStub()) {
            connect.positionSaved = false;
            try (var service = Service.start(database, connect.url(), VAULT.url(), NO_TOPICS)) {
                assertThat(service.probe("liveness")).isEqualTo(200);
                assertThat(service.ready()).as("nothing would catch changes made now").isFalse();
                assertThat(service.changeStream().get("/state")).isEqualTo("starting");
                assertThat(service.changeStream().json().path("waitingBytes").isNull()).isTrue();

                connect.start();
                await().atMost(Duration.ofSeconds(10)).until(() -> connect.positionsAsked.get() >= 2);
                assertThat(service.ready()).as("registered, but no position saved").isFalse();

                connect.positionSaved = true;
                await().atMost(Duration.ofSeconds(10)).until(service::ready);
                assertThat(connect.changes).as("registered once").containsExactly("PUT /config");
            }
            connect.stop();

            try (var service = Service.start(database, connect.url(), VAULT.url(), NO_TOPICS)) {
                assertThat(service.ready()).as("ready at once, with Connect down").isTrue();
                var payment = service.api.newPayment("m_demo");
                assertThat(service.api.charge("m_demo", payment, VAULT.approved(), null).get("/status")).isEqualTo("succeeded");
                await().untilAsserted(() -> {
                    var stream = service.changeStream();
                    assertThat(stream.get("/state")).isEqualTo("down");
                    assertThat(stream.get("/facts/0/key")).isEqualTo("stream-behind");
                    assertThat(stream.get("/facts/0/text")).isEqualTo("change stream behind: Kafka Connect doesn't answer");
                });

                connect.start();
                await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(service.changeStream().get("/facts/0/text"))
                        .as("running, as far as Connect knows, but no reader on the slot")
                        .isEqualTo("change stream behind: nobody reads the replication slot"));
                assertThat(connect.changes).as("the same config isn't sent again").containsExactly("PUT /config");
            }
        }
    }

    @Test
    void aFailedTaskIsRestarted() throws Exception {
        var database = Postgres.newDatabase("failed_task");
        try (var connect = new ConnectStub()) {
            connect.start();
            try (var service = Service.start(database, connect.url(), VAULT.url(), NO_TOPICS)) {
                await().atMost(Duration.ofSeconds(10)).until(service::ready);

                connect.taskState = "FAILED";

                await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                        assertThat(connect.changes).contains("POST /restart?includeTasks=true&onlyFailed=true"));
                assertThat(service.ready()).isTrue();
            }
        }
    }

    @Test
    void aStartDoesNotWaitForKafka() throws Exception {
        var database = Postgres.newDatabase("no_kafka");
        var before = Instant.now();
        try (var service = Service.start(database, "http://127.0.0.1:1", VAULT.url(), "--PAYMENTS_CREATE_TOPICS=true",
                "--PAYMENTS_REGISTER_CONNECTOR=false", "--KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:1")) {
            assertThat(service.ready()).isTrue();
            assertThat(Duration.between(before, Instant.now())).as("declaring topics gives up after 10 s")
                    .isLessThan(Duration.ofSeconds(9));
        }
    }

    @Test
    void sizesAreReadable() {
        assertThat(ChangeStreamState.size(0)).isEqualTo("0 bytes");
        assertThat(ChangeStreamState.size(10_500)).isEqualTo("10.5 kB");
        assertThat(ChangeStreamState.size(1_234_567)).isEqualTo("1.2 MB");
    }
}
