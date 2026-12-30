package com.engineeringwithspringboot.showcase.uber.ride.rides;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.ride.support.Api;
import com.engineeringwithspringboot.showcase.uber.ride.support.Contract;
import com.engineeringwithspringboot.showcase.uber.ride.support.Postgres;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** contracts/vectors/rides.json, to the millisecond: in a database whose clock stands still. */
@DirtiesContext
class VectorsTest extends RideTest {

    private static final String DATABASE = Postgres.another();
    private static final JsonNode VECTORS = Contract.vectors("rides");

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> Postgres.url(DATABASE));
        registry.add("ride.jobs.overdue-every", () -> "1h");          // the sweep comes when the test calls it
    }

    @Autowired
    OverdueSearches overdue;

    @BeforeEach
    void theClockStandsStill() {
        Postgres.admin(DATABASE, "CREATE OR REPLACE FUNCTION this_moment() RETURNS timestamptz LANGUAGE sql VOLATILE "
                + "AS $$ SELECT timestamptz '2026-12-30 09:00:00.120Z' $$");
    }

    private static List<JsonNode> cases(String name, int size) {
        var cases = new ArrayList<JsonNode>();
        VECTORS.required(name).forEach(cases::add);
        assertThat(cases).hasSize(size);
        return cases;
    }

    private static void answered(Api.Reply reply, JsonNode vector, String field) {
        assertThat(reply.status()).as("%s: %s", vector, reply.body()).isEqualTo(vector.required(field).asInt());
        if (reply.status() >= 400) {
            isProblem(reply, reply.status(), vector.required("code").asString());
        }
    }

    /** A ride in this state; with a driver if it ever had one. */
    private UUID rideThatIs(String status, String rider, String driver, boolean cancelledAfterMatch) {
        var ride = ride(rider);
        var matched = List.of("MATCHED", "PICKED_UP", "COMPLETED").contains(status) || cancelledAfterMatch;
        db.sql("UPDATE rides SET status = ?, driver_id = ? WHERE id = ?").params(status, matched ? driver : null, ride).update();
        if (List.of("MATCHED", "PICKED_UP").contains(status)) {
            db.sql("UPDATE drivers SET ride_id = ? WHERE driver_id = ?").params(ride, driver).update();
        }
        return ride;
    }

    @Test
    void steps() {
        for (var vector : cases("steps", 30)) {
            var ada = rider();
            var dee = driver();
            var step = vector.required("step").asString();
            var ride = rideThatIs(vector.required("status").asString(), ada, dee, step.startsWith("driver") && vector.required("status").asString().equals("CANCELLED"));
            var answer = switch (step) {
                case "rider cancels the search" -> cancel(ada, ride, "MATCHING");
                case "rider cancels the match" -> cancel(ada, ride, "MATCHED");
                case "driver cancels the match" -> cancel(dee, ride, "MATCHED");
                case "driver picks up" -> step(dee, ride, "pickup");
                case "driver completes" -> step(dee, ride, "complete");
                default -> throw new IllegalStateException(step);
            };
            answered(answer, vector, "answer");
            assertThat(status(ride)).as("%s", vector).isEqualTo(vector.required("after").asString());
            if (answer.status() == 409) {
                assertThat(answer.text("rideStatus")).isEqualTo(vector.required("status").asString());
            } else if (answer.status() == 200) {
                assertThat(answer.text("status")).isEqualTo(vector.required("after").asString());
            }
        }
    }

    @Test
    void overdue() {
        for (var giveUp : new boolean[] {false, true}) {
            for (var vector : cases("overdue", 6)) {
                var ride = rideThatIs(vector.required("status").asString(), rider(), driver(), false);
                db.sql("UPDATE rides SET match_by = this_moment() + interval '1 millisecond' WHERE id = ?").param(ride).update();
                giveUp(ride, giveUp);
                assertThat(status(ride)).as("a millisecond early").isEqualTo(vector.required("status").asString());
                db.sql("UPDATE rides SET match_by = this_moment() WHERE id = ?").param(ride).update();
                giveUp(ride, giveUp);
                assertThat(status(ride)).as("%s", vector).isEqualTo(vector.required("after").asString());
            }
        }
        assertThat(api.internal("POST", "/internal/rides/" + UUID.randomUUID() + "/give-up", null).status()).isEqualTo(204);
    }

    private void giveUp(UUID ride, boolean asked) {
        if (asked) {
            assertThat(api.internal("POST", "/internal/rides/" + ride + "/give-up", null).status()).isEqualTo(204);
        } else {
            overdue.sweep();
        }
    }

    @Test
    void requests() {
        for (var vector : cases("requests", 13)) {
            var ada = rider();
            var kind = vector.required("fare").asString();
            var fare = fare(kind.equals("somebody else's") ? rider() : ada);
            if (kind.startsWith("has its ride")) {
                request(ada, fare).ok();
                db.sql("UPDATE rides SET status = 'COMPLETED' WHERE fare_id = ?").param(fare).update();
            }
            var other = vector.required("otherRide").isNull() ? null : rideThatIs(vector.required("otherRide").asString(), ada, driver(), false);
            if (kind.endsWith("has run out")) {
                db.sql("UPDATE fares SET expires_at = this_moment() WHERE id = ?").param(fare).update();
            }
            var answer = request(ada, fare);
            answered(answer, vector, "answer");
            if ("ride-active".equals(answer.code())) {
                assertThat(answer.text("rideId")).isEqualTo(other.toString());
            }
            assertThat(count("SELECT count(*) FROM rides WHERE fare_id = ?", fare)).as("%s", vector).isEqualTo(answer.status() < 400 ? 1 : 0);
        }
    }

    @Test
    void answers() {
        for (var vector : cases("answers", 17)) {
            var ada = rider();
            var dee = driver();
            var ride = ride(ada);
            var offer = offered(ride, dee);
            var outcome = vector.required("outcome").asString(null);
            var status = vector.required("status").asString();
            db.sql("UPDATE offers SET outcome = ?, expires_at = this_moment() + ? * interval '1 millisecond' WHERE id = ?")
                    .params(outcome, vector.required("endsInMs").asInt(), offer).update();
            db.sql("UPDATE rides SET status = ?, driver_id = ? WHERE id = ?").params(status, "ACCEPTED".equals(outcome) ? dee : null, ride).update();
            var another = vector.required("onAnotherRide").asBoolean() ? ride(rider()) : null;
            db.sql("UPDATE drivers SET offer_id = NULL, offer_until = NULL, ride_id = ? WHERE driver_id = ? AND ?")
                    .params(another, dee, another != null || outcome != null).update();

            answered(answer(dee, offer, vector.required("answer").asString()), vector, "http");
            assertThat(outcome(offer)).as("%s", vector).isEqualTo(vector.required("outcomeAfter").asString("none"));
            assertThat(status(ride)).as("%s", vector).isEqualTo(vector.required("statusAfter").asString());
            assertThat(db.sql("SELECT offer_id FROM drivers WHERE driver_id = ?").param(dee).query((row, n) -> row.getString(1) == null).single())
                    .as("no rest after an answer: %s", vector).isTrue();
        }
    }

    @Test
    void offers() {
        for (var vector : cases("offers", 17)) {
            var dee = vector.at("/driver/car").asBoolean() ? driver() : rider();
            var ride = ride(rider());
            if (vector.required("anotherOfferOpen").asBoolean()) {
                offered(ride, driver());
            }
            db.sql("UPDATE rides SET status = ?, match_by = this_moment() + ? * interval '1 millisecond' WHERE id = ?")
                    .params(vector.required("status").asString(), vector.required("leftMs").asInt(), ride).update();
            var until = vector.at("/driver/offerUntilMs");
            db.sql("""
                    UPDATE drivers SET ride_id = ?::uuid, offer_id = CASE WHEN ?::int IS NOT NULL THEN gen_random_uuid() END,
                           offer_until = this_moment() + ?::int * interval '1 millisecond' WHERE driver_id = ?""")
                    .params(vector.at("/driver/onRide").asBoolean() ? UUID.randomUUID() : null, until.isNull() ? null : until.asInt(),
                            until.isNull() ? null : until.asInt(), dee).update();

            var free = vector.required("answer").asInt() == 200 || !"driver-busy".equals(vector.required("code").asString(null));
            var taken = api.internal("POST", "/internal/drivers/taken", "{\"driverIds\": [\"" + dee + "\"]}").ok();
            assertThat(taken.body().required("taken")).as("what an offer would say: %s", vector).hasSize(free ? 0 : 1);

            var id = UUID.randomUUID();
            var answer = offer(ride, id, dee);
            answered(answer, vector, "answer");
            assertThat(count("SELECT count(*) FROM offers WHERE id = ?", id)).as("%s", vector).isEqualTo(answer.status() == 200 ? 1 : 0);
            if (answer.status() == 200) {
                assertThat(count("SELECT extract(epoch FROM expires_at - offered_at) * 1000 FROM offers WHERE id = ?", id)).as("%s", vector)
                        .isEqualTo(vector.required("windowMs").asInt());
                assertThat(count("SELECT count(*) FROM offers o JOIN drivers d ON d.offer_id = o.id AND d.offer_until = o.expires_at WHERE o.id = ?", id)).isEqualTo(1);
            }
        }
    }
}
