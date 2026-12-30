package com.engineeringwithspringboot.showcase.uber.city.phone;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.city.map.Place;
import java.util.Random;
import org.junit.jupiter.api.Test;

class WheelsTest {

    private static final Place CENTRE = new Place(-26.2041, 28.0473);

    @Test
    void theyStayInTheirPartOfTownAt8MetresASecondAndRestNoLongerThan90Seconds() {
        for (int seed = 0; seed < 20; seed++) {
            var wheels = new Wheels(CENTRE, 500, new Random(seed));
            int resting = 0;
            int longest = 0;
            double driven = 0;
            for (int second = 0; second < 3_600; second++) {
                var before = wheels.here();
                double step = before.metresTo(wheels.move(1));
                driven += step;
                resting = step == 0 ? resting + 1 : 0;
                longest = Math.max(longest, resting);
                assertThat(step).isLessThan(8.001);
                assertThat(CENTRE.metresTo(wheels.here())).isLessThan(500.5);
            }
            assertThat(longest).isBetween(10, 91);
            assertThat(driven).isGreaterThan(3_000);
        }
    }

    @Test
    void anErrandIsAStraightLineAndThenTheyWait() {
        var wheels = new Wheels(CENTRE, 100, new Random(1));
        var far = CENTRE.plus(0, 2_000);
        wheels.errand(far);
        double left = wheels.here().metresTo(far);
        wheels.move(10);
        assertThat(wheels.here().metresTo(far)).isBetween(left - 80.1, left - 79.9);
        wheels.move(1_000);
        assertThat(wheels.move(10)).isEqualTo(far);
        wheels.errand(null);
        for (int second = 0; second < 400; second++) {
            wheels.move(1);
        }
        assertThat(CENTRE.metresTo(wheels.here())).as("back in their part of town").isLessThan(100.5);
    }
}
