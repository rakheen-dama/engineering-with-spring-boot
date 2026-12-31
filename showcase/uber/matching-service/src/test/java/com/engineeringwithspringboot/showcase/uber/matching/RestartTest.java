package com.engineeringwithspringboot.showcase.uber.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.matching.support.Instance;
import com.engineeringwithspringboot.showcase.uber.matching.support.PushStub.Phone;
import com.engineeringwithspringboot.showcase.uber.matching.support.World;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

/** The service dies or is stopped in the middle of its work, in a process of its own. The searches are in Temporal, and go on. */
class RestartTest {

    /** J5.1. The silent driver isn't asked twice, their ten seconds go on; and gap 15: who asks after the kill doesn't wait for 45 s. */
    @Test
    void killedInTheMiddleOfAnOffer() {
        try (var world = new World(); var first = new Instance(world).awaitReady()) {
            int area = World.area();
            world.driver("eli", area, 100, Phone.SILENT);
            world.driver("dee", area, 300, Phone.ACCEPT);
            var ada = world.request(area);
            world.awaitAsked(ada, "eli", 20);
            first.kill();
            try (var second = new Instance(world)) {
                int elsewhere = World.area();
                world.driver("finn", elsewhere, 100, Phone.ACCEPT);
                var cas = world.request(elsewhere);
                world.awaitStatus(cas, "MATCHED", 25);

                world.awaitStatus(ada, "MATCHED", 35);
                assertThat(world.rides.asked(ada)).containsExactly("eli", "dee");
                assertThat(world.rides.driver(ada)).isEqualTo("dee");
                assertThat(World.overlapping(world.rides.offers(ada))).isEmpty();
                assertThat(second.log()).doesNotContain("NonDeterministic");
            }
        }
    }

    /** Killed between making the offer and pushing it: the same offer again, not another one. It has ended meanwhile, so Finn is next. */
    @Test
    void killedBeforeThePush() {
        var never = new CountDownLatch(1);
        try (var world = new World(); var first = new Instance(world).awaitReady()) {
            int area = World.area();
            world.driver("dee", area, 300, Phone.SILENT);
            world.driver("finn", area, 400, Phone.ACCEPT);
            world.push.hold(never);
            var ada = world.request(area);
            world.awaitAsked(ada, "dee", 20);
            first.kill();
            world.push.hold(new CountDownLatch(0));
            try (var second = new Instance(world)) {
                world.awaitStatus(ada, "MATCHED", 50);
                assertThat(world.rides.asked(ada)).containsExactly("dee", "finn");
                assertThat(World.overlapping(world.rides.offers(ada))).isEmpty();
                var deesOffer = "/offers/" + world.rides.offers(ada).getFirst().offerId();
                assertThat(world.rides.calls()).as("asked for again under its id").filteredOn(c -> c.path().endsWith(deesOffer)).hasSize(2);
                assertThat(second.log()).doesNotContain("NonDeterministic");
            }
        } finally {
            never.countDown();
        }
    }

    /** Gap 14: what has begun is finished, once, and the next instance goes on without waiting for the first one's time limits. */
    @Test
    void stoppedInTheMiddleOfAStep() throws InterruptedException {
        try (var world = new World(); var first = new Instance(world).awaitReady()) {
            int area = World.area();
            world.driver("dee", area, 100, Phone.ACCEPT);
            world.push.slow(Duration.ofMillis(1_500));
            var ada = world.request(area);
            world.awaitAsked(ada, "dee", 20);
            var stopping = Instant.now();
            first.stop();                                                 // the push is under way
            assertThat(first.endsWithin(Duration.ofSeconds(12))).isTrue();
            assertThat(Duration.between(stopping, Instant.now())).as("it waited for the push").isGreaterThan(Duration.ofSeconds(1));
            assertThat(first.log()).doesNotContain("stopping with work unfinished");

            try (var second = new Instance(world).awaitReady()) {
                world.awaitStatus(ada, "MATCHED", 5);
                int next = World.area();
                world.driver("finn", next, 100, Phone.ACCEPT);
                var cas = world.request(next);
                world.awaitStatus(cas, "MATCHED", 10);                      // its partitions were given back, too
                assertThat(world.rides.asked(ada)).containsExactly("dee");
                assertThat(world.rides.calls()).as("the offer was made once").filteredOn(c -> c.method().equals("PUT")
                        && c.path().contains(ada.toString())).hasSize(1);
                assertThat(world.push.calls()).filteredOn(c -> c.path().equals("/push/dee")).hasSize(1);
                assertThat(second.log()).doesNotContain("NonDeterministic");
            }
        }
    }

    /** The lesson's surge: eight at the back exit, where nobody looks at their phone, 24 at the main gate, and a restart. */
    @Test
    void stoppedInACrowd() throws InterruptedException {
        try (var world = new World(); var first = new Instance(world).awaitReady()) {
            int back = World.area();
            int main = World.area();
            for (int i = 0; i < 3; i++) {
                world.driver("silent-" + i, back, 50 * i, Phone.SILENT);
            }
            for (int i = 0; i < 24; i++) {
                world.driver("ready-" + i, main, 50 * i, Phone.ACCEPT);
            }
            var atTheBack = new ArrayList<UUID>();
            var atTheGate = new ArrayList<UUID>();
            for (int i = 0; i < 8; i++) {
                atTheBack.add(world.request(back, Duration.ofSeconds(35)));
            }
            for (int i = 0; i < 24; i++) {
                atTheGate.add(world.request(main));
            }
            first.stop();
            try (var second = new Instance(world)) {
                atTheGate.forEach(ride -> world.awaitStatus(ride, "MATCHED", 40));
                atTheBack.forEach(ride -> world.awaitStatus(ride, "NO_DRIVERS", 45));
                assertThat(atTheGate.stream().map(world.rides::driver)).doesNotHaveDuplicates();
                assertThat(atTheBack).allSatisfy(ride -> assertThat(World.overlapping(world.rides.offers(ride))).isEmpty());
                assertThat(second.log()).doesNotContain("NonDeterministic");
            }
            assertThat(first.endsWithin(Duration.ofSeconds(1))).isTrue();
        }
    }
}
