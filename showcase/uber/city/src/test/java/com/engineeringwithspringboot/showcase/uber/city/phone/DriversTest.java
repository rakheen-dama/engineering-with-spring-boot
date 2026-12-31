package com.engineeringwithspringboot.showcase.uber.city.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.city.map.Place;
import com.engineeringwithspringboot.showcase.uber.city.support.App;
import com.engineeringwithspringboot.showcase.uber.city.support.CityTest;
import com.engineeringwithspringboot.showcase.uber.city.support.FakeKerbline;
import com.engineeringwithspringboot.showcase.uber.city.support.FakeKerbline.Reply;
import com.engineeringwithspringboot.showcase.uber.city.support.FakeKerbline.Request;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The city's own drivers by the rules of contracts/phone.md, seen from Kerbline's side. */
class DriversTest {

    private static final String OFFERS = "/api/driver/offers/.*";
    private static final String PICKUP = "/api/rides/.*/pickup";
    private static final String COMPLETE = "/api/rides/.*/complete";
    private static final String OFF_DUTY = "/api/driver/off-duty";

    private final FakeKerbline kerbline = new FakeKerbline();
    private App app;

    @BeforeEach
    void open() {
        app = new App(kerbline.url()).ready();
        kerbline.requests.clear();
    }

    @AfterEach
    void close() {
        app.close();
        kerbline.close();
    }

    @Test
    void theyAreIntroducedAndOnDutyWhenTheAnswerComes() {
        var answer = app.sendDrivers(10, 25, 20);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().get("drivers").toString()).isEqualTo("{\"onDuty\":10,\"silent\":2,\"onRide\":0}");
        assertThat(kerbline.people.get("sim-7").toString()).contains("\"name\":\"Sim 7\"", "\"plate\":\"SIM 007\"", "\"car\":\"");
        var centre = new Place(-26.2041, 28.0473);
        for (int i = 0; i < 10; i++) {
            assertThat(kerbline.requests("sim-" + i, "POST", "/api/driver/back")).as("a rest is over").hasSize(1);
            var ping = kerbline.pings("sim-" + i).getFirst();
            assertThat(ping.body().get("seq").asInt()).isEqualTo(1);
            assertThat(centre.metresTo(new Place(ping.body().get("lat").asDouble(), ping.body().get("lng").asDouble()))).isLessThan(1_001);
            assertThat(ping.length()).as("the gateway refuses a body without its length").isNotNull();
            assertThat(ping.traceparent()).as("not worth a trace").endsWith("-00");
        }
        assertThat(kerbline.pings("sim-.*").stream().map(ping -> ping.body().get("session").asString()).distinct()).hasSize(10);
    }

    /** Gap 8: the lesson's phone counted it as sent, and a parked driver was gone for 10 s. */
    @Test
    void aPingThatIsNotTakenGoesOutAgainAfterTwoSecondsWithTheNextNumber() {
        var refusals = List.of(Reply.problem(503, "positions-unavailable"), Reply.problem(503, "busy"), Reply.NONE, new Reply(200, "{}"));
        var pings = new AtomicInteger();
        kerbline.instead = request -> !request.path().equals("/api/driver/position") ? null
                : pings.getAndIncrement() < refusals.size() ? refusals.get(pings.get() - 1) : null;

        assertThat(app.sendDrivers(1, 0, 20).body().at("/drivers/onDuty").asInt()).as("nobody has heard them").isZero();

        within(12).until(() -> onDuty() == 1);
        var sent = kerbline.pings("sim-0");
        assertThat(sent).extracting(ping -> ping.body().get("seq").asInt()).startsWith(1, 2, 3, 4, 5);
        for (int i = 1; i < 5; i++) {
            assertThat(sent.get(i).at() - sent.get(i - 1).at()).as("ping %d", i + 1).isBetween(1_700L, 2_700L);
        }
    }

    @Test
    void aPingThatNobodyAnswersIsGivenUpAfterTwoSeconds() {
        kerbline.instead = request -> {
            if (request.path().equals("/api/driver/position") && request.body().get("seq").asInt() == 1) {
                pause(5_000);
            }
            return null;
        };
        app.sendDrivers(1, 0, 20);
        within(4).until(() -> onDuty() == 1);
        assertThat(kerbline.pings("sim-0")).extracting(ping -> ping.body().get("seq").asInt()).startsWith(1, 2);
    }

    /** It won't get better by trying: the phone goes off duty. */
    @Test
    void whoMayNotBeOnDutyStopsPinging() {
        kerbline.instead = request -> request.path().equals("/api/driver/position") ? Reply.problem(400, "invalid-request") : null;
        app.sendDrivers(1, 0, 20);
        within(5).until(() -> kerbline.requests("sim-0", "POST", OFF_DUTY).size() == 1);
        pause(3_000);
        assertThat(kerbline.pings("sim-0")).hasSize(1);
    }

    @Test
    void aPushMakesThemLookAndTheyThinkSayYesAndDrive() {
        app.sendDrivers(1, 0, 4);
        pause(500);
        int looks = looks("sim-0");
        pause(2_500);
        assertThat(looks("sim-0")).as("nothing on the screen: nothing to ask").isEqualTo(looks);

        var offer = kerbline.offer("sim-0", 10);
        assertThat(app.push("sim-0", offer).status()).isEqualTo(202);
        app.push("sim-0", offer);                                      // twice, as providers do
        within(5).until(() -> kerbline.requests("sim-0", "POST", COMPLETE).size() == 1 || onRide() == 1);

        within(8).until(() -> kerbline.requests("sim-0", "POST", COMPLETE).size() == 1);
        var yes = kerbline.requests("sim-0", "PUT", OFFERS);
        assertThat(yes).as("once").hasSize(1);
        assertThat(yes.getFirst().path()).endsWith(offer);
        assertThat(yes.getFirst().body().toString()).isEqualTo("{\"answer\":\"ACCEPT\"}");
        var pickup = kerbline.requests("sim-0", "POST", PICKUP);
        assertThat(pickup).hasSize(1);
        assertThat(pickup.getFirst().at() - yes.getFirst().at()).as("half of the ride").isBetween(1_800L, 3_000L);
        assertThat(kerbline.requests("sim-0", "POST", COMPLETE).getFirst().at() - yes.getFirst().at()).as("all of it").isBetween(3_800L, 5_000L);
        assertThat(looks("sim-0")).as("every 2 s while there is something on the screen").isGreaterThan(looks + 3);
        within(2).until(() -> onRide() == 0 && onDuty() == 1);
    }

    /** A push that came while nothing was offered any more shows nothing. */
    @Test
    void whatCountsIsWhatKerblineSays() {
        app.sendDrivers(1, 0, 20);
        app.push("sim-0", "5f0c1c5e-7a0b-4a51-9d0c-3f1c2b7a9e10");
        assertThat(app.push("nobody", "5f0c1c5e-7a0b-4a51-9d0c-3f1c2b7a9e10").status()).as("nor does the provider say").isEqualTo(202);
        pause(3_000);
        assertThat(kerbline.requests("sim-0", "PUT", OFFERS)).isEmpty();
    }

    @Test
    void theSilentOnesNeverAnswer() {
        app.sendDrivers(1, 100, 20);
        app.push("sim-0", kerbline.offer("sim-0", 4));
        pause(6_000);
        assertThat(looks("sim-0")).as("the phone has shown it").isGreaterThan(2);
        assertThat(kerbline.requests("sim-0", "PUT", OFFERS)).isEmpty();
    }

    /** Kerbline has the yes; the phone doesn't know, and says it again. */
    @Test
    void anAnswerThatGotLostIsSaidAgain() {
        app.sendDrivers(1, 0, 60);
        var lost = new AtomicInteger();
        kerbline.lose = request -> request.is("PUT", OFFERS) && lost.getAndIncrement() < 2;
        app.push("sim-0", kerbline.offer("sim-0", 10));
        within(8).until(() -> onRide() == 1);
        assertThat(kerbline.requests("sim-0", "PUT", OFFERS)).hasSize(3);
    }

    @Test
    void anAcceptanceIsNotTriedOnceItsOfferHasEnded() {
        app.sendDrivers(1, 0, 60);
        kerbline.instead = request -> request.is("PUT", OFFERS) ? Reply.problem(503, "database-unavailable") : null;
        app.push("sim-0", kerbline.offer("sim-0", 3));                 // the yes after 2 s, again after 2.5 s, and 3.5 s would be too late
        pause(7_000);
        assertThat(kerbline.requests("sim-0", "PUT", OFFERS)).hasSize(2);
    }

    @Test
    void aRideThatTheRiderCancelledIsOverForThemToo() {
        app.sendDrivers(1, 0, 30);
        app.push("sim-0", kerbline.offer("sim-0", 10));
        within(5).until(() -> onRide() == 1);
        kerbline.rides.values().forEach(ride -> ride.status = "CANCELLED");
        within(4).until(() -> onRide() == 0);
        assertThat(onDuty()).isEqualTo(1);
        app.push("sim-0", kerbline.offer("sim-0", 10));
        within(5).until(() -> onRide() == 1);
    }

    @Test
    void theyGoHomeInOrder() {
        app.sendDrivers(3, 100, 4);
        kerbline.ride("sim-1", "MATCHED");
        app.push("sim-1", "5f0c1c5e-7a0b-4a51-9d0c-3f1c2b7a9e10");     // it looks, and finds a ride
        var open = kerbline.offer("sim-2", 30);
        app.push("sim-2", open);
        within(3).until(() -> onRide() == 1 && looks("sim-2") > 1);

        var answer = app.api.send("DELETE", CityTest.GATEWAY, "gwen", "/api/city/drivers", null);
        assertThat(answer.body().get("drivers").toString()).as("one finishes a ride").isEqualTo("{\"onDuty\":1,\"silent\":1,\"onRide\":1}");
        assertThat(kerbline.requests("sim-2", "PUT", OFFERS)).singleElement()
                .satisfies(no -> assertThat(no.body().toString()).isEqualTo("{\"answer\":\"DECLINE\"}"));
        within(8).until(() -> onDuty() == 0 && onRide() == 0);

        for (var driver : List.of("sim-0", "sim-1", "sim-2")) {
            var off = kerbline.requests(driver, "POST", OFF_DUTY);
            assertThat(off).as(driver).hasSize(1);
            assertThat(off.getFirst().body().get("session")).isEqualTo(kerbline.pings(driver).getFirst().body().get("session"));
            assertThat(kerbline.pings(driver)).as("no ping after it").allSatisfy(ping -> assertThat(ping.at()).isLessThanOrEqualTo(off.getFirst().at()));
        }
        assertThat(kerbline.requests("sim-1", "POST", OFF_DUTY).getFirst().at())
                .isGreaterThanOrEqualTo(kerbline.requests("sim-1", "POST", COMPLETE).getFirst().at());

        app.push("sim-0", kerbline.offer("sim-0", 10));                // a search had chosen them a moment before
        within(2).until(() -> kerbline.requests("sim-0", "PUT", OFFERS).stream().map(Request::body)
                .anyMatch(no -> no.toString().contains("DECLINE")));
    }

    /** Every answer to their yes gets lost, and they are told to go home: Kerbline has them on a ride, and a rider would wait for ever. */
    @Test
    void nobodyGoesHomeWithoutKnowingWhetherTheyHaveARide() {
        app.sendDrivers(1, 0, 2);
        kerbline.lose = request -> request.is("PUT", OFFERS);
        app.push("sim-0", kerbline.offer("sim-0", 10));
        within(5).until(() -> kerbline.requests("sim-0", "PUT", OFFERS).size() == 1);
        app.api.send("DELETE", CityTest.GATEWAY, "gwen", "/api/city/drivers", null);

        within(15).until(() -> !kerbline.requests("sim-0", "POST", OFF_DUTY).isEmpty());
        assertThat(kerbline.requests("sim-0", "PUT", OFFERS)).hasSize(4);
        assertThat(kerbline.requests("sim-0", "POST", COMPLETE)).as("the ride was finished first").hasSize(1);
    }

    /** The ping that is under way might be taken after "off duty" and put them back on the map: it is waited for. */
    @Test
    void offDutyComesAfterThePingThatIsUnderWay() {
        var slow = new AtomicInteger();
        kerbline.instead = request -> {
            if (request.path().equals("/api/driver/position")) {
                slow.incrementAndGet();
                pause(1_200);
                slow.decrementAndGet();
            }
            return request.path().equals(OFF_DUTY) && slow.get() > 0 ? Reply.problem(500, "unexpected") : null;
        };
        app.sendDrivers(1, 0, 20);
        kerbline.lose = request -> request.path().equals("/api/driver/position");       // so it pings all the time
        app.api.send("DELETE", CityTest.GATEWAY, "gwen", "/api/city/drivers", null);
        within(6).until(() -> !kerbline.requests("sim-0", "POST", OFF_DUTY).isEmpty());
        assertThat(kerbline.requests("sim-0", "POST", OFF_DUTY)).as("not while one was under way").hasSize(1);
    }

    @Test
    void offDutyIsSaidThreeTimesAtMost() {
        app.sendDrivers(1, 0, 20);
        kerbline.instead = request -> request.path().equals(OFF_DUTY) ? Reply.problem(503, "positions-unavailable") : null;
        app.api.send("DELETE", CityTest.GATEWAY, "gwen", "/api/city/drivers", null);
        within(6).until(() -> onDuty() == 0);
        assertThat(kerbline.requests("sim-0", "POST", OFF_DUTY)).hasSize(3);
    }

    @Test
    void moreThanAreFreeAreRefusedAndWhoIsHomeIsFreeAtOnce() {
        assertThat(app.sendDrivers(150, 20, 20).body().at("/drivers").toString()).isEqualTo("{\"onDuty\":150,\"silent\":30,\"onRide\":0}");
        var tooMany = app.sendDrivers(51, 0, 20);
        assertThat(tooMany.status()).isEqualTo(400);
        assertThat(tooMany.body().at("/errors/0/field").asString()).isEqualTo("count");
        assertThat(onDuty()).as("none of them").isEqualTo(150);
        assertThat(app.sendDrivers(50, 0, 20).body().at("/drivers/onDuty").asInt()).isEqualTo(200);

        app.api.send("DELETE", CityTest.GATEWAY, "gwen", "/api/city/drivers", null);
        assertThat(onDuty()).isZero();
        assertThat(app.sendDrivers(200, 0, 20).body().at("/drivers/onDuty").asInt()).as("the same numbers, new phones").isEqualTo(200);
        assertThat(app.context.getBean(MeterRegistry.class).find("http.client.requests").timers())
                .as("no address with an id in it is a label").extracting(timer -> timer.getId().getTag("uri")).containsOnly("none");
    }

    private int onDuty() {
        return app.city().at("/drivers/onDuty").asInt();
    }

    private int onRide() {
        return app.city().at("/drivers/onRide").asInt();
    }

    private int looks(String driver) {
        return kerbline.requests(driver, "GET", "/api/driver").size();
    }

    private static ConditionFactory within(int seconds) {
        return await().atMost(Duration.ofSeconds(seconds)).pollInterval(Duration.ofMillis(50));
    }

    private static void pause(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
