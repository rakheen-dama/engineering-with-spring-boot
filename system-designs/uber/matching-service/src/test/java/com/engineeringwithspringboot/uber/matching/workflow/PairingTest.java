package com.engineeringwithspringboot.uber.matching.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.uber.matching.step.Candidate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PairingTest {

    @Test
    void theNearestDriverGoesToWhoeverHasNobodyElse() {
        // The first rider's nearest is x, 400 m away; y is 500 m away. The second has x at 200 m and y at 1,100 m.
        var choice = Pairing.choose(List.of(
                List.of(new Candidate("x", 400), new Candidate("y", 500)),
                List.of(new Candidate("x", 200), new Candidate("y", 1_100))));
        assertThat(choice).containsExactly("y", "x");
    }

    @Test
    void aDriverServesOneRiderAndSomebodyIsLeftOut() {
        var choice = Pairing.choose(List.of(List.of(new Candidate("x", 100)), List.of(new Candidate("x", 50)), List.of()));
        assertThat(choice).containsExactly(null, "x", null);
        assertThat(Pairing.choose(List.of())).isEmpty();
    }

    /** Against every possible pairing, for a few hundred small towns. */
    @Test
    void nothingBeatsIt() {
        var random = new Random(11);
        for (int town = 0; town < 300; town++) {
            var riders = new ArrayList<List<Candidate>>();
            for (int r = 0; r < 1 + random.nextInt(5); r++) {
                var candidates = new ArrayList<Candidate>();
                for (int d = 0; d < 5; d++) {
                    if (random.nextInt(3) > 0) {
                        candidates.add(new Candidate("d" + d, random.nextInt(1, 3_000)));
                    }
                }
                riders.add(candidates);
            }
            var choice = Pairing.choose(riders);
            double cost = 0;
            for (int r = 0; r < riders.size(); r++) {
                var driver = choice.get(r);
                cost += driver == null ? 1e6 : riders.get(r).stream().filter(c -> c.driverId().equals(driver))
                        .findFirst().orElseThrow().metres();
            }
            var used = choice.stream().filter(d -> d != null).toList();
            assertThat(new HashSet<>(used)).as("nobody is chosen twice").hasSameSizeAs(used);
            assertThat(cost).isCloseTo(best(riders, 0, new HashSet<>()), within(1e-6));
        }
    }

    private static double best(List<List<Candidate>> riders, int from, Set<String> taken) {
        if (from == riders.size()) {
            return 0;
        }
        double best = 1e6 + best(riders, from + 1, taken);
        for (var candidate : riders.get(from)) {
            if (taken.add(candidate.driverId())) {
                best = Math.min(best, candidate.metres() + best(riders, from + 1, taken));
                taken.remove(candidate.driverId());
            }
        }
        return best;
    }
}
