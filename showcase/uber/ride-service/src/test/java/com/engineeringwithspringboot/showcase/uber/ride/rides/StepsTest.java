package com.engineeringwithspringboot.showcase.uber.ride.rides;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.ride.support.Api;
import com.engineeringwithspringboot.showcase.uber.ride.support.Contract;
import com.engineeringwithspringboot.showcase.uber.ride.support.Neighbours;
import com.engineeringwithspringboot.showcase.uber.ride.support.Neighbours.Reply;
import com.engineeringwithspringboot.showcase.uber.ride.support.Races;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import com.engineeringwithspringboot.showcase.uber.ride.support.Together;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** From the request to the end, and who may do what; and two steps that meet (gap 4). */
@ExtendWith(OutputCaptureExtension.class)
class StepsTest extends RideTest {

    @Test
    void aWholeRide() {
        var ada = rider();
        var dee = driver();
        var ride = matched(ada, dee);
        for (var who : List.of(ada, dee)) {
            var page = api.get(who, "/api/rides/" + ride).ok();
            Contract.fits("get", "/api/rides/{rideId}", page);
            assertThat(page.body().required("driver").toString()).isEqualTo("{\"name\":\"Dee\",\"car\":\"Blue Toyota Corolla\",\"plate\":\"KRB 104\"}");
            assertThat(page.text("status")).isEqualTo("MATCHED");
            assertThat(page.fact("region")).isEqualTo("Region 85bcc223fffffff, shard 2 of 3; 1 region asked");
            assertThat(page.fact("asked")).isEqualTo("1 driver asked");
        }
        var pickedUp = step(dee, ride, "pickup").ok();
        Contract.fits("post", "/api/rides/{rideId}/pickup", pickedUp);
        assertThat(step(dee, ride, "pickup").ok().text("pickedUpAt")).as("said again").isEqualTo(pickedUp.text("pickedUpAt"));
        assertThat(row(dee)).isEqualTo("- " + ride);
        var completed = step(dee, ride, "complete").ok();
        Contract.fits("post", "/api/rides/{rideId}/complete", completed);
        assertThat(completed.text("endedAt")).isNotNull();
        assertThat(row(dee)).isEqualTo("- -");

        var next = matched(ada, dee);
        assertThat(step(dee, ride, "complete").ok().text("endedAt")).as("said again").isEqualTo(completed.text("endedAt"));
        assertThat(row(dee)).as("still on the next one").isEqualTo("- " + next);
    }

    @Test
    void cancelledAfterTheMatchByEither() {
        var ada = rider();
        var dee = driver();
        for (var who : List.of(ada, dee)) {
            var ride = matched(ada, dee);
            var cancelled = cancel(who, ride, "MATCHED").ok();
            Contract.fits("post", "/api/rides/{rideId}/cancel", cancelled);
            assertThat(cancelled.text("cancelledBy")).isEqualTo(who.equals(ada) ? "RIDER" : "DRIVER");
            assertThat(cancelled.body().at("/driver/name").asString()).isEqualTo("Dee");
            assertThat(row(dee)).as("free at once").isEqualTo("- -");
            assertThat(cancel(ada, ride, "MATCHED").ok().body().required("cancelledBy")).as("said again").isEqualTo(cancelled.body().required("cancelledBy"));
            assertThat(api.get(dee, "/api/rides/" + ride).ok().text("status")).as("the driver can still read it").isEqualTo("CANCELLED");
        }
    }

    /** Gap 12, J4.5: as if it weren't there, and nothing has happened to it. */
    @Test
    void notYours() {
        var ada = rider();
        var dee = driver();
        var ben = rider();
        var finn = driver();
        var searching = ride(rider());
        offered(searching, finn);
        isProblem(api.get(finn, "/api/rides/" + searching), 404, "not-found");
        var ride = matched(ada, dee);
        var before = db.sql("SELECT rides::text FROM rides WHERE id = ?").param(ride).query(String.class).single();
        for (var who : List.of(ben, finn)) {
            isProblem(api.get(who, "/api/rides/" + ride), 404, "not-found");
            isProblem(api.get(who, "/api/rides/" + ride + "/car"), 404, "not-found");
            isProblem(cancel(who, ride, "MATCHED"), 404, "not-found");
            isProblem(step(who, ride, "pickup"), 404, "not-found");
            isProblem(step(who, ride, "complete"), 404, "not-found");
        }
        isProblem(step(ada, ride, "pickup"), 404, "not-found");
        isProblem(step(ada, UUID.randomUUID(), "pickup"), 404, "not-found");
        assertThat(db.sql("SELECT rides::text FROM rides WHERE id = ?").param(ride).query(String.class).single()).isEqualTo(before);
        isInvalid(cancel(ada, ride, "PICKED_UP"), "while");
        isInvalid(api.post(ada, "/api/rides/" + ride + "/cancel", "{}"), "while");
        isInvalid(api.get(ada, "/api/rides/no-uuid"), "rideId");
    }

    /** Whoever comes first wins, and the other one is told. Both orders. */
    @Test
    void anAcceptanceMeetsACancellation() {
        var ada = rider();
        var dee = driver();
        for (int i = 0; i < 3; i++) {
            var ride = ride(ada);
            var offer = offered(ride, dee);
            var answers = Races.inLine(ride, () -> answer(dee, offer, "ACCEPT"), () -> cancel(ada, ride, "MATCHING"));
            assertThat(answers.getFirst().status()).isEqualTo(200);
            isProblem(answers.getLast(), 409, "ride-changed");
            assertThat(answers.getLast().text("rideStatus")).isEqualTo("MATCHED");
            assertThat(status(ride) + " " + row(dee)).isEqualTo("MATCHED - " + ride);
            cancel(ada, ride, "MATCHED").ok();

            var second = ride(ada);
            var open = offered(second, dee);
            var others = Races.inLine(second, () -> cancel(ada, second, "MATCHING"), () -> answer(dee, open, "ACCEPT"));
            assertThat(others.getFirst().status()).isEqualTo(200);
            isProblem(others.getLast(), 409, "ride-closed");
            assertThat(status(second) + " " + row(dee) + " " + outcome(open)).isEqualTo("CANCELLED - - WITHDRAWN");
        }
    }

    /** J4.4: sent at the same moment, a new ride each time. */
    @Test
    void anAcceptanceAndACancellationAtTheSameMoment() {
        var ada = rider();
        var dee = driver();
        for (int i = 0; i < 24; i++) {
            var ride = ride(ada);
            var offer = offered(ride, dee);
            var answers = Together.run(2, n -> n == 0 ? answer(dee, offer, "ACCEPT") : cancel(ada, ride, "MATCHING"));
            var state = answers.get(0).status() + " " + answers.get(1).status() + " " + status(ride) + " " + row(dee);
            assertThat(state).isIn("200 409 MATCHED - " + ride, "409 200 CANCELLED - -");
            if (state.startsWith("200")) {
                cancel(ada, ride, "MATCHED").ok();
            }
        }
    }

    @Test
    void aCancellationMeetsThePickup() {
        var ada = rider();
        var dee = driver();
        for (var pickupFirst : new boolean[] {true, false}) {
            var ride = matched(ada, dee);
            var answers = new ArrayList<Api.Reply>(pickupFirst
                    ? Races.inLine(ride, () -> step(dee, ride, "pickup"), () -> cancel(ada, ride, "MATCHED"))
                    : Races.inLine(ride, () -> cancel(ada, ride, "MATCHED"), () -> step(dee, ride, "pickup")));
            assertThat(answers.getFirst().status()).isEqualTo(200);
            isProblem(answers.getLast(), 409, "ride-changed");
            assertThat(status(ride) + " " + row(dee)).isEqualTo(pickupFirst ? "PICKED_UP - " + ride : "CANCELLED - -");
            if (pickupFirst) {
                step(dee, ride, "complete").ok();
            }
        }
        for (int i = 0; i < 12; i++) {
            var ride = matched(ada, dee);
            var answers = Together.run(2, n -> n == 0 ? step(dee, ride, "pickup") : cancel(ada, ride, "MATCHED"));
            assertThat(answers.get(0).status() + " " + answers.get(1).status() + " " + status(ride))
                    .isIn("200 409 PICKED_UP", "409 200 CANCELLED");
            if (status(ride).equals("PICKED_UP")) {
                step(dee, ride, "complete").ok();
            }
        }
    }

    @Test
    void whereTheCarIs(CapturedOutput log) {
        var ada = rider();
        var dee = driver();
        isProblem(api.get(ada, "/api/rides/" + ride(ada) + "/car"), 404, "not-found");
        ada = rider();
        var ride = matched(ada, dee);
        var path = "/api/rides/" + ride + "/car";
        var unheard = api.get(ada, path).ok();
        Contract.fits("get", "/api/rides/{rideId}/car", unheard);
        assertThat(unheard.body().required("position").isNull()).isTrue();
        Neighbours.positions(nth -> new Reply(200, "{\"position\": {\"lat\": -26.2, \"lng\": 28.4, \"seenAt\": \"2026-12-30T09:00:00.120Z\", \"more\": 1}}"));
        var seen = api.get(ada, path).ok();
        Contract.fits("get", "/api/rides/{rideId}/car", seen);
        assertThat(seen.body().required("position").toString()).isEqualTo("{\"lat\":-26.2,\"lng\":28.4,\"seenAt\":\"2026-12-30T09:00:00.120Z\"}");
        assertThat(Neighbours.asked()).containsExactly("/internal/drivers/" + dee + "/position " + TO_LOCATION);

        Neighbours.positions(nth -> new Reply(503, "{\"code\": \"positions-unavailable\"}"));
        isProblem(api.get(ada, path), 503, "car-unavailable");
        assertThat(log).as("it has answered, and says in its own log why").doesNotContain("location-service isn't answering");
        Neighbours.positions(nth -> {
            Thread.sleep(3_000);
            return new Reply(200, "{\"position\": null}");
        });
        long began = System.nanoTime();
        isProblem(api.get(ada, path), 503, "car-unavailable");
        assertThat(System.nanoTime() - began).as("given up after a second").isLessThan(2_500_000_000L);
        assertThat(log).containsOnlyOnce("location-service isn't answering");
        api.get(ada, "/api/rides/" + ride).ok();
        step(dee, ride, "pickup").ok();
        step(dee, ride, "complete").ok();
        isProblem(api.get(ada, path), 404, "not-found");
    }

    @Test
    void theTripsOfBoth() {
        var ada = rider();
        var dee = driver();
        var rides = new ArrayList<String>();
        for (int i = 0; i < 5; i++) {
            var ride = matched(ada, dee);
            step(dee, ride, "pickup").ok();
            step(dee, ride, "complete").ok();
            rides.addFirst(ride.toString());
        }
        db.sql("UPDATE rides SET requested_at = (SELECT max(requested_at) FROM rides WHERE rider_id = :ada) WHERE rider_id = :ada").param("ada", ada).update();
        rides.sort(java.util.Comparator.reverseOrder());                         // all at the same moment: by id
        var alone = ride(ada);
        assertThat(trips(dee, 50)).containsExactlyElementsOf(rides);
        cancel(ada, alone, "MATCHING").ok();
        rides.addFirst(alone.toString());
        ride(ada);
        assertThat(trips(ada, 50)).as("the one that is under way isn't among them").containsExactlyElementsOf(rides);
        assertThat(trips(ada, 2)).as("page by page").containsExactlyElementsOf(rides);
        assertThat(trips(ada, 6)).containsExactlyElementsOf(rides);
        for (var bad : List.of("limit=0", "limit=51", "limit=x", "cursor=%", "cursor=abc", "cursor=" + "x".repeat(201))) {
            isProblem(api.get(ada, "/api/rides?" + bad.replace("%", "")  + (bad.endsWith("%") ? "!" : "")), 400, "invalid-request");
        }
    }

    private List<String> trips(String who, int limit) {
        var ids = new ArrayList<String>();
        String cursor = null;
        do {
            var page = api.get(who, "/api/rides?limit=" + limit + (cursor == null ? "" : "&cursor=" + cursor)).ok();
            Contract.fits("get", "/api/rides", page);
            page.body().required("items").forEach(ride -> ids.add(ride.required("rideId").asString()));
            cursor = page.text("nextCursor");
        } while (cursor != null);
        return ids;
    }
}
