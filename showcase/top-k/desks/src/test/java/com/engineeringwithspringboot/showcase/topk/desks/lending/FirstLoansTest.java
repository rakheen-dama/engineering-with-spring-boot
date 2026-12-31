package com.engineeringwithspringboot.showcase.topk.desks.lending;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.desks.support.App;
import com.engineeringwithspringboot.showcase.topk.desks.support.FakeDueslip;
import com.engineeringwithspringboot.showcase.topk.desks.support.Postgres;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** contracts/stand-in.md, "The first loans". */
class FirstLoansTest {

    @Test
    void thirtyThousandOnceWhateverIsSwitched() {
        var database = Postgres.fresh();
        var began = Instant.now();
        try (var dueslip = new FakeDueslip(Map.of())) {
            dueslip.mood = (request, arrival) -> 503;
            try (var app = App.on(database, dueslip, "desks.first-loans=30000")) {
                await().until(() -> app.ask("GET", "/api/demo/desks", null, App.TOKEN).statusCode() == 200 && app.standing().at("/loans/lent").asInt() == 30_000);
                app.press("PUT", "/api/demo/line", "{\"cut\":true}");
                app.press("PUT", "/api/demo/van", "{\"outOfReach\":true}");
                assertThat(app.standing().get("ready").asBoolean()).isFalse();
            }
            dueslip.mood = (request, arrival) -> null;
            try (var app = App.on(database, dueslip, "desks.first-loans=30000", "DESKS_RETRY_FIRST=5s", "DESKS_RETRY_MOST=5s")) {
                await().until(() -> app.ask("GET", "/api/demo/desks", null, App.TOKEN).statusCode() == 200);
                app.press("PUT", "/api/demo/line", "{\"cut\":true}");
                await().atMost(Duration.ofSeconds(20)).until(() -> app.standing().get("ready").asBoolean());
                assertThat(app.standing().at("/loans/handedIn").asInt()).as("not once more").isEqualTo(30_000);
                assertThat(app.standing().at("/loans/lent").asInt()).isEqualTo(30_000);
            }
            assertThat(dueslip.counted()).isEqualTo(30_000);
            var times = dueslip.requests.stream().flatMap(r -> App.JSON.readTree(r.body()).get("loans").valueStream())
                    .map(loan -> Instant.parse(loan.get("loanedAt").asString())).sorted().toList();
            assertThat(times.getFirst()).isBetween(began.minus(Duration.ofDays(6)).minusMillis(1), began.minus(Duration.ofDays(5)));
            assertThat(times.getLast()).isBetween(began.minus(Duration.ofHours(8)), Instant.now().minus(Duration.ofHours(2)));
        }
    }
}
