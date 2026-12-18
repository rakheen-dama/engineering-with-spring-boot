package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Api;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Postgres;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.VaultStub;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Postgres freezes under load. What waits for it is bounded: a few requests for a second each, and the rest are refused
 * at once, before anything is written down. Without that, the waiting requests fill the heap and the process dies.
 */
class DatabaseOutageTest {

    private static final int LIMIT = 20;
    private static final int POOL = 5;               // Service's PAYMENTS_DB_POOL

    private record Timed(Api.Reply reply, Duration took) {
    }

    @Test
    void whatWaitsForADatabaseThatIsAwayIsBounded() throws Exception {
        try (var postgres = Postgres.container()) {
            postgres.start();
            try (var service = Service.start(Postgres.url(postgres, "payments"), "http://127.0.0.1:1", new VaultStub().url(),
                    "--PAYMENTS_CREATE_TOPICS=false", "--PAYMENTS_REGISTER_CONNECTOR=false",
                    "--API_MAX_CONCURRENT_REQUESTS=" + LIMIT)) {
                assertThat(service.api.create("m_demo", 100).status()).isEqualTo(201);
                var docker = postgres.getDockerClient();
                docker.pauseContainerCmd(postgres.getContainerId()).exec();
                var answers = new ArrayList<Timed>();
                try {
                    answers.addAll(atOnce(service.api, 5 * LIMIT));
                } finally {
                    docker.unpauseContainerCmd(postgres.getContainerId()).exec();
                }

                assertThat(answers).allMatch(answer -> answer.reply().status() == 503);
                var refused = answers.stream().filter(answer -> "busy".equals(answer.reply().get("/code"))).toList();
                assertThat(refused).hasSizeGreaterThanOrEqualTo(3 * LIMIT);
                assertThat(refused).allMatch(answer -> answer.took().toMillis() < 1000, "refused before the wait was over");
                // Who had one of the pool's connections to the frozen server finds out by the socket's timeout, 10 s.
                assertThat(answers).filteredOn(answer -> answer.took().toMillis() > 4000).hasSizeLessThanOrEqualTo(POOL);

                assertThat(payments(postgres)).as("nothing refused was written down").isEqualTo(1);
                await().atMost(Duration.ofSeconds(20)).until(() -> service.api.create("m_demo", 100).status() == 201);
            }
        }
    }

    private static ArrayList<Timed> atOnce(Api api, int requests) throws Exception {
        var together = new CountDownLatch(1);
        var sent = new ArrayList<Future<Timed>>();
        var answers = new ArrayList<Timed>();
        try (var clients = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < requests; i++) {
                sent.add(clients.submit(() -> {
                    together.await();
                    long start = System.nanoTime();
                    var reply = api.create("m_demo", 100);
                    return new Timed(reply, Duration.ofNanos(System.nanoTime() - start));
                }));
            }
            together.countDown();
            for (var answer : sent) {
                answers.add(answer.get());
            }
        }
        return answers;
    }

    private static int payments(PostgreSQLContainer postgres) throws SQLException {
        try (var admin = DriverManager.getConnection(Postgres.url(postgres, "payments"), "postgres", "postgres");
             var rows = admin.createStatement().executeQuery("SELECT count(*) FROM payment_intents")) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
