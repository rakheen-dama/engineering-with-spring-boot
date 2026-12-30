package com.engineeringwithspringboot.showcase.uber.matching.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PairingTest {

    static Stream<JsonNode> cases() throws IOException {
        return JsonMapper.builder().build().readTree(Files.readString(Path.of("../contracts/vectors/pairing.json"))).required("cases").valueStream();
    }

    /** contracts/vectors/pairing.json. Where two choices are equally good, another one is right too. */
    @ParameterizedTest
    @MethodSource("cases")
    void theContractsCases(JsonNode c) {
        var riders = c.required("riders").valueStream().map(rider -> rider.valueStream()
                .map(d -> new Candidate(d.required("driverId").asString(), d.required("metres").asDouble())).toList()).toList();
        var chosen = Pairing.choose(riders);
        assertThat(chosen).hasSameSizeAs(riders);
        assertThat(matched(chosen)).hasSize(c.required("matched").asInt()).doesNotHaveDuplicates();
        assertThat(metres(riders, chosen)).isCloseTo(c.required("metres").asDouble(), within(1e-6));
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
            var chosen = Pairing.choose(riders);
            assertThat(matched(chosen)).doesNotHaveDuplicates();
            assertThat(metres(riders, chosen) + 1e6 * (riders.size() - matched(chosen).size()))
                    .isCloseTo(best(riders, 0, new HashSet<>()), within(1e-6));
        }
    }

    private static List<String> matched(List<String> chosen) {
        return chosen.stream().filter(driver -> driver != null).toList();
    }

    private static double metres(List<? extends List<Candidate>> riders, List<String> chosen) {
        double metres = 0;
        for (int r = 0; r < riders.size(); r++) {
            var driver = chosen.get(r);
            metres += driver == null ? 0 : riders.get(r).stream().filter(c -> c.driverId().equals(driver)).findFirst().orElseThrow().metres();
        }
        return metres;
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
