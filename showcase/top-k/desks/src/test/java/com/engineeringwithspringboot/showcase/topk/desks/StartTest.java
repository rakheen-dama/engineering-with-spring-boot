package com.engineeringwithspringboot.showcase.topk.desks;

import static com.engineeringwithspringboot.showcase.topk.desks.support.Patience.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.desks.books.Books;
import com.engineeringwithspringboot.showcase.topk.desks.support.App;
import com.engineeringwithspringboot.showcase.topk.desks.support.Postgres;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** It starts with its database and without Dueslip. */
class StartTest {

    @Test
    void itAnswersItsProbesOnItsOwnPort() {
        try (var app = new App()) {
            for (var probe : new String[] {"liveness", "readiness"}) {
                var answer = app.manage("/actuator/health/" + probe);
                assertThat(answer.statusCode()).as(probe).isEqualTo(200);
                assertThat(answer.body()).contains("\"status\":\"UP\"");
            }
            assertThat(app.manage("/actuator/prometheus").body()).contains("jvm_memory_used_bytes");
            assertThat(app.get("/actuator/health").statusCode()).as("on the public port nobody is anybody without a token").isEqualTo(401);
        }
    }

    /** With a variable that isn't set, or is still what .env.example says, it doesn't start, and says which one. */
    @ParameterizedTest
    @ValueSource(strings = "DESK_PASS_KEY")
    void notWithoutItsSecret(String variable) {
        for (var setting : new String[] {variable, variable + "=", variable + "=change-me"}) {
            assertThatThrownBy(() -> new App(setting).close()).as(setting)
                    .rootCause().hasMessageContaining("at least 32 characters").hasMessageNotContaining("change-me");
        }
    }

    /** Its database comes later, and it is ready then without being touched. */
    @Test
    void itStartsWithoutItsDatabase() {
        var database = Postgres.fresh();
        Postgres.close(database);
        try (var app = new App("DESKS_DB_URL=" + Postgres.url(database))) {
            assertThat(app.manage("/actuator/health/liveness").statusCode()).isEqualTo(200);
            assertThat(app.manage("/actuator/health/readiness").statusCode()).isEqualTo(503);
            var answer = app.ask("GET", "/api/demo/desks", null, App.TOKEN);
            assertThat(answer.statusCode()).isEqualTo(503);
            assertThat(answer.body()).contains("\"code\":\"books-unavailable\"");

            Postgres.open(database);
            await().atMost(Duration.ofSeconds(10)).until(() -> app.ask("GET", "/api/demo/desks", null, App.TOKEN).statusCode() == 200);
            assertThat(app.manage("/actuator/health/readiness").statusCode()).isEqualTo(200);
        }
    }

    /** Off, as by default: nobody lends, and there are no buttons. */
    @Test
    void withoutTheDemoThereIsNothing() {
        try (var app = new App("DEMO=false", "OPENING_FIGURES")) {
            assertThat(app.ask("GET", "/api/demo/desks", null, App.TOKEN).statusCode()).isEqualTo(404);
            assertThat(app.context.getBeanNamesForType(Books.class)).isEmpty();
        }
    }

    @Test
    void notWithoutTitles() {
        assertThatThrownBy(() -> new App("OPENING_FIGURES").close()).rootCause().hasMessageContaining("OPENING_FIGURES");
    }
}
