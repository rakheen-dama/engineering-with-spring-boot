package com.engineeringwithspringboot.showcase.uber.ride.rides;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.ride.support.Api;
import com.engineeringwithspringboot.showcase.uber.ride.support.Contract;
import com.engineeringwithspringboot.showcase.uber.ride.support.Postgres;
import com.engineeringwithspringboot.showcase.uber.ride.support.Races;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import com.engineeringwithspringboot.showcase.uber.ride.support.Together;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** One offer at a time, and what silence, an answer and a failed push mean for the next one. */
class OffersTest extends RideTest {

    private Api.Reply now(String driver) {
        var now = api.get(driver, "/api/driver").ok();
        Contract.fits("get", "/api/driver", now);
        return now;
    }

    @Test
    void anOfferAsTheDriverSeesIt() {
        var ride = ride(rider());
        var dee = driver();
        assertThat(now(dee).body().required("offer").isNull()).isTrue();
        var id = UUID.randomUUID();
        var made = offer(ride, id, dee).ok();
        Contract.fitsInternal("put", "/internal/rides/{rideId}/offers/{offerId}", made);
        assertThat(made.body().required("over").asBoolean() || made.text("outcome") != null).isFalse();
        assertThat(Duration.between(Instant.parse(made.text("offeredAt")), Instant.parse(made.text("expiresAt")))).isEqualTo(Duration.ofSeconds(10));
        assertThat(offer(ride, id, dee).ok().body()).as("made again under the same id").isEqualTo(made.body());

        var card = now(dee).body().required("offer");
        assertThat(card.required("offerId").asString()).isEqualTo(id.toString());
        assertThat(card.required("expiresAt")).isEqualTo(made.body().required("expiresAt"));
        assertThat(card.has("destination")).isFalse();
        var page = db.sql("SELECT rider_id FROM rides WHERE id = ?").param(ride).query(String.class).single();
        var seen = api.get(page, "/api/rides/" + ride).ok();
        assertThat(seen.fact("reserved")).isEqualTo("Driver reserved until {at}");
        assertThat(seen.fact("asked")).isEqualTo("1 driver asked");

        var accepted = answer(dee, id, "ACCEPT").ok();
        Contract.fits("put", "/api/driver/offers/{offerId}", accepted);
        assertThat(accepted.body().at("/ride/rideId").asString()).isEqualTo(ride.toString());
        assertThat(answer(dee, id, "ACCEPT").ok().body().at("/ride/status").asString()).as("the same yes again").isEqualTo("MATCHED");
        assertThat(answer(dee, id, "DECLINE").ok().body().at("/ride/status").asString()).as("a no after a yes whose answer got lost").isEqualTo("MATCHED");
        assertThat(offer(ride, id, dee).ok().text("outcome")).isEqualTo("ACCEPTED");
    }

    @Test
    void somebodyElsesOffer() {
        var ride = ride(rider());
        var offer = offered(ride, driver());
        var eli = driver();
        isProblem(answer(eli, offer, "ACCEPT"), 404, "not-found");
        isProblem(answer(eli, offer, "DECLINE"), 404, "not-found");
        isProblem(answer(eli, UUID.randomUUID(), "ACCEPT"), 404, "not-found");
        isInvalid(answer(eli, offer, "MAYBE"), "answer");
        assertThat(outcome(offer)).isEqualTo("none");
        var other = ride(rider());
        isProblem(offer(other, offer, eli), 404, "not-found");
        isProblem(withdraw(other, offer), 404, "not-found");
        isProblem(offer(UUID.randomUUID(), UUID.randomUUID(), eli), 404, "not-found");
    }

    /** J3: silence isn't a no. Saying anything ends the rest, also a yes that comes too late. */
    @Test
    void theRestAndWhatEndsIt() {
        var eli = driver();
        for (var end : List.of("ACCEPT", "DECLINE", "back")) {
            var silent = offered(ride(rider()), eli);
            isProblem(offer(ride(rider()), UUID.randomUUID(), eli), 409, "driver-busy");
            assertThat(back(eli).body().required("offer").isNull()).as("back never ends an open offer").isFalse();
            ended(silent, 5);

            var resting = now(eli);
            assertThat(resting.fact("resting")).isEqualTo("Offer not answered: left alone until {at}");
            assertThat(Duration.between(Instant.parse(resting.text("serverTime")), Instant.parse(resting.text("restingUntil"))))
                    .isBetween(Duration.ofSeconds(110), Duration.ofSeconds(115));
            isProblem(offer(ride(rider()), UUID.randomUUID(), eli), 409, "driver-busy");
            if (end.equals("back")) {
                back(eli);
                back(eli);
            } else if (end.equals("ACCEPT")) {
                isProblem(answer(eli, silent, end), 409, "offer-over");
            } else {
                answer(eli, silent, end).ok();
            }
            assertThat(now(eli).text("restingUntil")).isNull();
            assertThat(outcome(silent)).isEqualTo(end.equals("DECLINE") ? "DECLINED" : "none");
            answer(eli, offered(ride(rider()), eli), "DECLINE").ok();
        }
        ended(offered(ride(rider()), eli), 121);
        assertThat(now(eli).text("restingUntil")).as("over by itself").isNull();
        offered(ride(rider()), eli);
    }

    private Api.Reply back(String driver) {
        var back = api.post(driver, "/api/driver/back", null).ok();
        Contract.fits("post", "/api/driver/back", back);
        return back;
    }

    /** Somebody else has the driver's row for a while. The offer lasts ten seconds from when it is theirs, not from before. */
    @Test
    void theClockIsReadOnceTheDriversRowIsHeld() throws Exception {
        var dee = driver();
        var ride = ride(rider());
        var id = UUID.randomUUID();
        assertThat(whileTheRowIsHeld(dee, 1_500, () -> offer(ride, id, dee)).status()).isEqualTo(200);
        assertThat(count("SELECT extract(epoch FROM expires_at - offered_at) * 1000 FROM offers WHERE id = ?", id)).isEqualTo(10_000);

        var eli = driver();
        var last = ride(rider());
        db.sql("UPDATE rides SET match_by = this_moment() + interval '6 seconds' WHERE id = ?").param(last).update();
        isProblem(whileTheRowIsHeld(eli, 1_500, () -> offer(last, UUID.randomUUID(), eli)), 409, "too-late");
        assertThat(row(eli)).isEqualTo("- -");
    }

    /** The yes came too late, and the row that says "rest" can't be emptied at once: it is tried again, and the phone hears the refusal. */
    @Test
    void aRefusedYesEndsTheRestAlsoIfThatTakesAnotherTry() throws Exception {
        var eli = driver();
        var silent = offered(ride(rider()), eli);
        ended(silent, 5);
        isProblem(whileTheRowIsHeld(eli, 3_400, () -> answer(eli, silent, "ACCEPT")), 409, "offer-over");
        assertThat(row(eli)).isEqualTo("- -");

        var again = offered(ride(rider()), eli);
        ended(again, 5);
        long began = System.nanoTime();
        isProblem(whileTheRowIsHeld(eli, 7_000, () -> {
            var answer = answer(eli, again, "ACCEPT");
            assertThat(Duration.ofNanos(System.nanoTime() - began)).as("before the gateway gives up").isLessThan(Duration.ofMillis(4_900));
            return answer;
        }), 409, "offer-over");
        assertThat(row(eli)).as("they rest until they say something").isEqualTo(again + " -");
        api.post(eli, "/api/driver/back", null).ok();
    }

    private Api.Reply whileTheRowIsHeld(String driver, int millis, Supplier<Api.Reply> request) throws Exception {
        try (var holder = Postgres.connect("rides"); var statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.execute("SELECT 1 FROM drivers WHERE driver_id = '" + driver + "' FOR UPDATE");
            var answer = Together.start(1, i -> request.get());
            Thread.sleep(millis);
            holder.commit();
            return Together.results(answer).getFirst();
        }
    }

    /** The phone was in a tunnel: the yes to Ada arrives after Dee has got an offer from Ben. */
    @Test
    void aLateYesDoesNotTouchANewerOffer() {
        var dee = driver();
        var late = offered(ride(rider()), dee);
        ended(late, 130);
        var bens = ride(rider());
        var newer = offered(bens, dee);
        isProblem(answer(dee, late, "ACCEPT"), 409, "offer-over");
        assertThat(row(dee)).isEqualTo(newer + " -");
        answer(dee, newer, "ACCEPT").ok();
        isProblem(answer(dee, late, "ACCEPT"), 409, "offer-over");
        assertThat(row(dee)).isEqualTo("- " + bens);
        assertThat(count("SELECT count(*) FROM rides WHERE driver_id = ?", dee)).isEqualTo(1);
    }

    /** J4.1: the rider has cancelled. The offer is gone, and its driver can be asked at once. */
    @Test
    void aCancelledSearchFreesTheDriver() {
        var ada = rider();
        var dee = driver();
        var ride = ride(ada);
        var offer = offered(ride, dee);
        cancel(ada, ride, "MATCHING").ok();
        assertThat(outcome(offer)).isEqualTo("WITHDRAWN");
        assertThat(now(dee).body().required("offer").isNull()).isTrue();
        assertThat(now(dee).text("restingUntil")).isNull();
        assertThat(api.get(ada, "/api/rides/" + ride).body().required("asked").asInt()).as("they had been asked").isEqualTo(1);
        offered(ride(rider()), dee);
    }

    /** Silence before the cancellation stays silence. */
    @Test
    void aCancellationDoesNotEndTheRest() {
        var ada = rider();
        var eli = driver();
        var ride = ride(ada);
        ended(offered(ride, eli), 1);
        cancel(ada, ride, "MATCHING").ok();
        assertThat(now(eli).text("restingUntil")).isNotNull();
    }

    /** Gap 6: nobody rests for a push that never came, also when the offer has ended meanwhile. */
    @Test
    void aFailedPushIsNobodysSilence() {
        var ada = rider();
        var dee = driver();
        var ride = ride(ada);
        for (var over : new boolean[] {false, true}) {
            var offer = offered(ride, dee);
            if (over) {
                ended(offer, 3);
            }
            var withdrawn = withdraw(ride, offer).ok();
            Contract.fitsInternal("post", "/internal/rides/{rideId}/offers/{offerId}/withdraw", withdrawn);
            assertThat(withdrawn.text("outcome")).isEqualTo("WITHDRAWN");
            assertThat(withdraw(ride, offer).ok().body()).as("said again").isEqualTo(withdrawn.body());
            assertThat(row(dee)).isEqualTo("- -");
            assertThat(now(dee).text("restingUntil")).isNull();
            isProblem(answer(dee, offer, "ACCEPT"), 409, "offer-over");
        }
        var page = api.get(ada, "/api/rides/" + ride).ok();
        assertThat(page.body().required("asked").asInt()).isZero();
        assertThat(page.fact("asked")).isNull();
        answer(dee, offered(ride, dee), "ACCEPT").ok();
    }

    @Test
    void aWithdrawalMeetsAnAcceptance() {
        var ada = rider();
        var dee = driver();
        for (int i = 0; i < 2; i++) {
            var ride = ride(ada);
            var offer = offered(ride, dee);
            var answers = Races.inLine(ride, () -> answer(dee, offer, "ACCEPT"), () -> withdraw(ride, offer));
            assertThat(answers.getFirst().status()).isEqualTo(200);
            assertThat(answers.getLast().ok().text("outcome")).isEqualTo("ACCEPTED");
            assertThat(status(ride) + " " + row(dee)).isEqualTo("MATCHED - " + ride);
            cancel(ada, ride, "MATCHED").ok();

            var second = ride(ada);
            var other = offered(second, dee);
            var others = Races.inLine(second, () -> withdraw(second, other), () -> answer(dee, other, "ACCEPT"));
            assertThat(others.getFirst().ok().text("outcome")).isEqualTo("WITHDRAWN");
            isProblem(others.getLast(), 409, "offer-over");
            assertThat(status(second) + " " + row(dee)).isEqualTo("MATCHING - -");
            cancel(ada, second, "MATCHING").ok();
        }
    }

    /** Two searches want the same driver, and two workers have the same search: one offer each time. */
    @Test
    void neverTwoOffersAtOnce() {
        var dee = driver();
        for (int i = 0; i < 10; i++) {
            var rides = Together.run(4, n -> ride(rider()));
            var answers = Together.run(4, n -> offer(rides.get(n), UUID.randomUUID(), dee));
            assertThat(answers.stream().filter(a -> a.status() == 200)).hasSize(1);
            answers.stream().filter(a -> a.status() != 200).forEach(a -> isProblem(a, 409, "driver-busy"));
            api.post(dee, "/api/driver/back", null).ok();
            db.sql("UPDATE drivers SET offer_id = NULL, offer_until = NULL WHERE driver_id = ?").param(dee).update();

            var ride = rides.getFirst();
            db.sql("UPDATE offers SET outcome = 'DECLINED' WHERE ride_id = ?").param(ride).update();
            var drivers = List.of(driver(), driver(), driver());
            var offers = Together.run(3, n -> offer(ride, UUID.randomUUID(), drivers.get(n)));
            assertThat(offers.stream().filter(a -> a.status() == 200)).hasSize(1);
            offers.stream().filter(a -> a.status() != 200).forEach(a -> isProblem(a, 409, "offer-open"));
        }
    }

    /** However it came to that (a row of the drivers put right by hand): two yeses at once are one ride. */
    @Test
    void twoYesesOfOneDriver() {
        var dee = driver();
        for (int i = 0; i < 10; i++) {
            var rides = List.of(ride(rider()), ride(rider()));
            var offers = rides.stream().map(ride -> {
                var offer = offered(ride, dee);
                db.sql("UPDATE drivers SET offer_id = NULL, offer_until = NULL WHERE driver_id = ?").param(dee).update();
                return offer;
            }).toList();
            var answers = Together.run(2, n -> answer(dee, offers.get(n), "ACCEPT"));
            assertThat(answers.stream().map(Api.Reply::status)).containsExactlyInAnyOrder(200, 409);
            assertThat(count("SELECT count(*) FROM rides WHERE driver_id = ? AND status = 'MATCHED'", dee)).isEqualTo(1);
            cancel(dee, rides.get(answers.getFirst().status() == 200 ? 0 : 1), "MATCHED").ok();
        }
    }

    @Test
    void whoIsTaken() {
        var free = driver();
        var asked = driver();
        var riding = driver();
        var notADriver = rider();
        offered(ride(rider()), asked);
        matched(rider(), riding);
        var taken = api.internal("POST", "/internal/drivers/taken",
                "{\"driverIds\": [\"" + String.join("\",\"", free, asked, riding, notADriver, "nobody-at-all") + "\"]}").ok();
        Contract.fitsInternal("post", "/internal/drivers/taken", taken);
        assertThat(taken.body().required("taken").valueStream().map(id -> id.asString())).containsExactlyInAnyOrder(asked, riding, notADriver, "nobody-at-all");
        assertThat(api.internal("POST", "/internal/drivers/taken", "{\"driverIds\": []}").ok().body().required("taken")).isEmpty();
        isInvalid(api.internal("POST", "/internal/drivers/taken", "{}"), "driverIds");
        isInvalid(api.internal("POST", "/internal/drivers/taken", "{\"driverIds\": [\"" + "x-1\",\"".repeat(400) + "x-1\"]}"), "driverIds");
        isProblem(api.internal("POST", "/internal/drivers/taken", "{\"driverIds\": [\"NOT AN ID\"]}"), 400, "invalid-request");
        isProblem(api.internal("POST", "/internal/drivers/taken", "{\"driverIds\": [null]}"), 400, "invalid-request");
    }

    @Test
    void anOfferThatIsNone() {
        var path = "/internal/rides/" + UUID.randomUUID() + "/offers/" + UUID.randomUUID();
        isInvalid(api.internal("PUT", path, "{}"), "driverId");
        isInvalid(api.internal("PUT", path, "{\"driverId\": \"dee\", \"windowMillis\": 1}"), "windowMillis");
        isInvalid(api.internal("PUT", path, "{\"driverId\": \"dee\", " + FOUND.replace("85bcc", "86bcc") + "}"), "search.region");
        isInvalid(api.internal("PUT", path, "{\"driverId\": \"dee\", " + FOUND.replace("\"shard\": 1", "\"shard\": 3") + "}"), "search.shard");
    }

    /** What the dispatcher sees, and the count of answers behind the scenes. */
    @Test
    void theSearchAndItsOffers() {
        var ada = rider();
        var ride = ride(ada);
        var eli = driver();
        var dee = driver();
        var finn = driver();
        ended(offered(ride, eli), 20);
        var no = offered(ride, dee);
        answer(dee, no, "DECLINE").ok();
        db.sql("UPDATE offers SET offered_at = offered_at - interval '10 seconds' WHERE id = ?").param(no).update();
        var unpushed = offered(ride, driver());
        withdraw(ride, unpushed).ok();
        offered(ride, finn);
        assertThat(api.get(ada, "/api/rides/" + ride).fact("asked")).isEqualTo("3 drivers asked: 1 said no, 1 didn't answer");

        var searches = api.get(ada, "/api/dispatch/rides?limit=200").ok();
        Contract.fits("get", "/api/dispatch/rides", searches);
        var search = searches.body().required("items").valueStream().filter(s -> s.at("/ride/rideId").asString().equals(ride.toString())).findFirst().orElseThrow();
        assertThat(search.required("offers").valueStream().map(o -> o.required("outcome").asString())).containsExactly("EXPIRED", "DECLINED", "WITHDRAWN", "OPEN");
        assertThat(search.at("/offers/0/metres").asInt()).isEqualTo(400);
        assertThat(api.get(ada, "/api/dispatch/rides?limit=1").ok().body().required("items")).hasSize(1);
        isInvalid(api.get(ada, "/api/dispatch/rides?limit=201"), "limit");
    }
}
