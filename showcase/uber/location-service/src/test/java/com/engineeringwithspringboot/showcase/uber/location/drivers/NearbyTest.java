package com.engineeringwithspringboot.showcase.uber.location.drivers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.showcase.uber.location.regions.Place;
import com.engineeringwithspringboot.showcase.uber.location.support.Contract;
import com.engineeringwithspringboot.showcase.uber.location.support.Ground;
import com.engineeringwithspringboot.showcase.uber.location.support.LocationTest;
import com.engineeringwithspringboot.showcase.uber.location.support.Together;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Who is found, where, and for how long. */
class NearbyTest extends LocationTest {

    @Test
    void theNearestFirst() {
        var here = somewhere();
        var eli = somebody("eli");
        var dee = somebody("dee");
        var finn = somebody("finn");
        onDuty(finn, Ground.from(here, 500, 0));
        onDuty(eli, Ground.from(here, 0, 100));
        onDuty(dee, Ground.from(here, -300, 0));

        var reply = search(here, 3_000, 10);
        Contract.fits("get", "/internal/drivers/nearby", reply);
        assertThat(near(here)).containsExactly(eli, dee, finn);
        assertThat(reply.body().required("drivers").get(1).required("metres").asDouble()).isCloseTo(300, within(2.0));
        assertThat(near(here, 3_000, 2)).containsExactly(eli, dee);
        assertThat(near(here, 200, 10)).containsExactly(eli);
        assertThat(near(Ground.from(here, 0, 50_000))).as("nobody is there: an empty list").isEmpty();
    }

    /** A driver moves on: found where they are, and only there. */
    @Test
    void aLatePingChangesNothing() {
        var here = somewhere();
        var there = Ground.from(here, 5_000, 0);
        var dee = somebody("dee");
        var monday = session();
        ping(dee, monday, 1, here);
        assertThat(ping(dee, monday, 3, there).status()).isEqualTo(204);
        assertThat(ping(dee, monday, 2, Ground.from(here, 100, 0)).status()).as("overtaken: ignored, not refused").isEqualTo(204);
        assertThat(near(here)).isEmpty();
        assertThat(near(there)).containsExactly(dee);

        ping(dee, session(), 1, here);
        assertThat(near(here)).as("the app was started again and counts from 1").containsExactly(dee);
    }

    /** Silent for more than 30 s: asking them would cost the rider ten seconds. */
    @Test
    void aSilentPhoneIsForgotten() {
        var here = somewhere();
        var gone = somebody("gone");
        var working = somebody("working");
        var session = onDuty(gone, here);
        var other = onDuty(working, here);
        clock.advance(Duration.ofSeconds(29));
        assertThat(near(here)).containsExactlyInAnyOrder(gone, working);
        ping(working, other, 2, here);
        clock.advance(Duration.ofSeconds(2));
        assertThat(near(here)).containsExactly(working);
        assertThat(position(gone).body().required("position").isNull()).as("where they were is still known, and how long ago").isFalse();

        ping(gone, session, 2, here);
        assertThat(near(here)).as("back again").containsExactlyInAnyOrder(gone, working);
    }

    /** 40 km in a straight line, a ping every 500 m: through several regions, never lost, never in two places. */
    @Test
    void aDriverWhoCrossesBordersIsInOnePlace() {
        var start = somewhere();
        var traveller = somebody("traveller");
        var session = session();
        for (int i = 1; i <= 80; i++) {
            var at = Ground.from(start, 0, 500 * i);
            ping(traveller, session, i, at);
            assertThat(near(at)).containsExactly(traveller);
            assertThat(near(Ground.from(at, 0, -3_300))).as("nobody was left behind at step %d", i).isEmpty();
        }
    }

    /** 1,500 drivers in 60 by 60 km, on three servers, and 100 riders who want the nearest one within 3 km. */
    @Test
    void theNearestIsFoundAcrossEveryBorderAndOnlyTheServersNeededAreAsked() {
        var centre = Ground.from(somewhere(), 0, 60_000);
        var random = new Random(10);
        var drivers = IntStream.range(0, 1_500).mapToObj(i -> around(centre, random)).toList();
        var name = somebody("d") + "-";
        for (int from = 0; from < drivers.size(); from += 100) {
            int first = from;
            Together.run(100, i -> ping(name + (first + i), session(), 1, drivers.get(first + i)));
        }
        long before = evals();
        int riders = 100;
        for (int r = 0; r < riders; r++) {
            var rider = around(centre, random);
            var nearest = IntStream.range(0, drivers.size()).boxed()
                    .min(Comparator.comparingDouble(i -> Ground.metres(rider, drivers.get(i)))).orElseThrow();
            assertThat(near(rider, 3_000, 1)).isEqualTo(Ground.metres(rider, drivers.get(nearest)) <= 3_000 ? List.of(name + nearest) : List.of());
        }
        assertThat((evals() - before) / (double) riders).as("servers asked per search").isBetween(1.0, 2.0);
    }

    @Test
    void whereADriverIs() {
        var dee = somebody("dee");
        var unknown = position(dee);
        Contract.fits("get", "/internal/drivers/{driverId}/position", unknown);
        assertThat(unknown.body().required("position").isNull()).isTrue();

        var here = somewhere();
        var session = onDuty(dee, here);
        var known = position(dee);
        Contract.fits("get", "/internal/drivers/{driverId}/position", known);
        assertThat(known.body().at("/position/lat").asDouble()).isEqualTo(here.lat());
        assertThat(known.body().at("/position/lng").asDouble()).isEqualTo(here.lng());
        assertThat(Instant.parse(known.body().at("/position/seenAt").asString())).isCloseTo(clock.instant(), within(Duration.ofSeconds(5)));

        offDuty(dee, session);
        assertThat(position(dee).body().required("position").isNull()).isTrue();
    }

    @Test
    void theDispatchersMap() {
        var here = new Place(-26.2041, 28.448121);                       // J1's, in contracts/vectors/regions.json
        var dee = somebody("dee");
        onDuty(dee, Ground.from(here, 400, 0));
        var reply = api.get("gwen", "/api/dispatch/drivers?lat=-26.2041&lng=28.448121");
        Contract.fits("get", "/api/dispatch/drivers", reply);
        assertThat(reply.body().required("drivers").findValuesAsString("driverId")).contains(dee);
        assertThat(reply.body().required("regions").findValuesAsString("region"))
                .containsExactlyInAnyOrder("85bcc223fffffff", "85bcc227fffffff", "85bcc237fffffff", "85bcc233fffffff");
        assertThat(reply.body().at("/facts/0/key").asString()).isEqualTo("regions-asked");
        assertThat(reply.body().at("/facts/0/text").asString()).isEqualTo("4 regions on 3 of 3 shards asked");
        assertThat(reply.text("serverTime")).matches(".*T\\d\\d:\\d\\d:\\d\\d(\\.\\d{3})?Z");

        var near = api.get("gwen", "/api/dispatch/drivers?lat=-26.2041&lng=28.448121&radiusMetres=100");
        assertThat(near.body().at("/facts/0/text").asString()).isEqualTo("1 region on 1 of 3 shards asked");
        assertThat(near.body().required("drivers")).isEmpty();
    }

    private long evals() {
        return redis().stream().mapToLong(server -> server.commands().info("commandstats").lines()
                .filter(line -> line.startsWith("cmdstat_eval:")).mapToLong(line -> Long.parseLong(line.replaceAll("^[^:]+:calls=(\\d+),.*", "$1"))).sum()).sum();
    }

    private static Place around(Place centre, Random random) {
        return Ground.from(centre, random.nextDouble(-30_000, 30_000), random.nextDouble(-30_000, 30_000));
    }
}
