package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Postgres hangs (a paused container), the worse of the two ways to lose it. Cached pages don't notice (problem 10: a
 * hit needs no connection); everything else is told so in time; and nothing has to be restarted afterwards.
 */
class DatabaseOutageTest {

    private static Stores stores;
    private static Instance app;
    private static Http http;

    @BeforeAll
    static void start() {
        stores = Stores.own();
        app = Instance.start(stores, "app-1");
        http = new Http(app);
    }

    @AfterAll
    static void stop() {
        app.close();
        stores.stop();
    }

    @Test
    void cachedPagesOutliveTheDatabase() throws Exception {
        long cached = app.shop().product("10.00");
        long other = app.shop().product("11.00");
        app.read(cached);
        stores.pause(stores.postgres);
        try {
            // Many more than may wait, all for pages that nobody has cached, so every turn and connection is taken.
            var stuck = new ArrayList<Future<Http.Answer>>();
            try (var readers = Executors.newVirtualThreadPerTaskExecutor()) {
                for (int i = 0; i < 100; i++) {
                    long product = other + 1_000 + i;
                    stuck.add(readers.submit(() -> http.get("/api/products/" + product)));
                }
                for (int i = 0; i < 20; i++) {
                    var answer = http.get("/api/products/" + cached);
                    assertThat(answer.text("/served/from")).isEqualTo("cache");
                    assertThat(answer.took()).isLessThan(Duration.ofSeconds(1));
                }
                assertThat(http.probe("liveness")).isEqualTo(200);
                assertThat(http.probe("traffic")).as("somebody has to serve the cached pages").isEqualTo(200);
            }
            for (var one : stuck) {
                assertThat(one.get().status()).isEqualTo(503);
                assertThat(one.get().text("/code")).isIn("busy", "database-unavailable");
                assertThat(one.get().took()).isLessThan(Duration.ofSeconds(6));
            }

            var miss = http.get("/api/products/" + other);
            assertThat(miss.status()).isEqualTo(503);
            assertThat(miss.text("/code")).isEqualTo("database-unavailable");
            assertThat(miss.took()).isLessThan(Duration.ofSeconds(5));
            var review = http.put("/api/products/" + cached + "/reviews/alice", "{\"rating\":4,\"comment\":\"\"}");
            assertThat(review.status()).isEqualTo(503);
            assertThat(review.took()).isLessThan(Duration.ofSeconds(4));
            assertThat(http.get("/api/products?category=pots").took()).isLessThan(Duration.ofSeconds(4));
            assertThat(http.probe("readiness")).isEqualTo(503);
            assertThat(http.get("/api/system/health").text("/services/database")).isEqualTo("DOWN");
            assertThat(http.get("/api/products/" + cached).json().at("/product/version").asLong()).isEqualTo(1);
        } finally {
            stores.unpause(stores.postgres);
        }
        await().atMost(Duration.ofSeconds(30)).ignoreExceptions().untilAsserted(() -> {
            assertThat(http.get("/api/products/" + other).status()).isEqualTo(200);
            assertThat(http.probe("readiness")).isEqualTo(200);
        });
        assertThat(http.put("/api/products/" + cached + "/reviews/alice", "{\"rating\":4,\"comment\":\"\"}").status()).isEqualTo(201);
        assertThat(http.get("/api/products/" + cached + "/check").json().at("/agrees").asBoolean()).isTrue();
    }
}
