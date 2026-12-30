package com.engineeringwithspringboot.uber.location.shard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A circle's regions hold every place inside the circle, wherever on Earth it is and however big a region is. */
class RegionsTest {

    @ParameterizedTest
    @CsvSource({"5, 3000", "5, 10000", "5, 50000", "7, 3000", "7, 10000", "4, 10000"})
    void nobodyInsideTheCircleIsInARegionThatIsNotAsked(int resolution, int radius) {
        var regions = new Regions(resolution);
        var random = new Random(7);
        for (int i = 0; i < 300; i++) {
            double lat = random.nextDouble(-75, 75);
            double lng = i % 10 == 0 ? 179.99 : random.nextDouble(-180, 180);        // also across the date line
            var asked = regions.touching(lat, lng, radius);
            assertThat(asked).first().isEqualTo(regions.of(lat, lng));
            for (int j = 0; j < 50; j++) {
                double angle = random.nextDouble(2 * Math.PI);
                double metres = radius * Math.sqrt(random.nextDouble());
                double north = Math.toDegrees(metres * Math.cos(angle) / 6_372_797);
                double east = Math.toDegrees(metres * Math.sin(angle) / 6_372_797 / Math.cos(Math.toRadians(lat)));
                assertThat(asked).contains(regions.of(lat + north, Math.IEEEremainder(lng + east, 360)));
            }
        }
    }
}
