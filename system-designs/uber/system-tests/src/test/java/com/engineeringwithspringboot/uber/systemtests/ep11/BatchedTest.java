package com.engineeringwithspringboot.uber.systemtests.ep11;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.systemtests.support.Api;
import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** A few seconds of patience, and one decision for everybody. */
class BatchedTest extends BatchContract {

    @Override
    String assignment() {
        return "batched";
    }

    /**
     * 60 people at one gate, 70 drivers around it. Each of them has the same ten nearest drivers: a batch that only knew
     * about those would serve ten people per window, and the last ones after half a minute.
     */
    @Test
    void aCrowdIsServedInOneOrTwoWindows() {
        var gate = CENTRE.plus(-50_000, 0);
        IntStream.range(0, 70).parallel().forEach(i -> driver("gate-driver-" + i, gate.plus(20 * i, 0)));
        var fares = IntStream.range(0, 60).parallel().mapToObj(i -> api.fare("gate-" + i, gate)).toList();
        IntStream.range(0, 60).parallel().forEach(i -> Api.rideOf(api.request("gate-" + i, fares.get(i))));
        eventually("everybody has a driver", Duration.ofSeconds(20), () -> offers.count(
                "SELECT count(*) FROM rides WHERE rider_id LIKE 'gate-%' AND status = 'MATCHED'"), 60L);
        long slowest = offers.count("""
                SELECT ceil(max(extract(epoch FROM closed_at - requested_at))) FROM rides WHERE rider_id LIKE 'gate-%'""");
        System.out.println("batched: 60 riders at one gate matched within " + slowest + " s");
        assertThat(slowest).as("seconds until the last one had a driver; a window is 4 s").isLessThanOrEqualTo(12);
    }

    /**
     * The first in line changes their mind, and 119 more come: more than one round takes. Somebody who has left can't be
     * answered, and that mustn't end the batch for those behind them. (Without a batch a rider goes on alone, 8 s later.)
     */
    @Test
    void whoeverLeavesDoesNotHoldUpTheLine() throws InterruptedException {
        var corner = CENTRE.plus(-100_000, 0);
        IntStream.range(0, 130).parallel().forEach(i -> driver("corner-driver-" + i, corner.plus(10 * i, 0)));
        var fares = IntStream.range(0, 119).parallel().mapToObj(i -> api.fare("corner-" + i, corner)).toList();
        var first = api.ride("leaver", corner);
        Thread.sleep(1_000);                                      // has joined; the window is 4 s
        assertThat(api.call(HttpMethod.POST, "leaver", "/v1/rides/" + first + "/cancel", null).status()).isEqualTo(204);
        IntStream.range(0, 119).parallel().forEach(i -> Api.rideOf(api.request("corner-" + i, fares.get(i))));

        eventually("everybody else has a driver", Duration.ofSeconds(25), () -> offers.count(
                "SELECT count(*) FROM rides WHERE rider_id LIKE 'corner-%' AND status = 'MATCHED'"), 119L);
        long slowest = offers.count("""
                SELECT ceil(max(extract(epoch FROM closed_at - requested_at))) FROM rides WHERE rider_id LIKE 'corner-%'""");
        System.out.println("batched: 119 riders behind one who left matched within " + slowest + " s");
        assertThat(slowest).as("seconds until the last one had a driver").isLessThanOrEqualTo(10);
    }
}
