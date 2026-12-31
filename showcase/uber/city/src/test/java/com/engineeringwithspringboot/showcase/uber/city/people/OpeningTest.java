package com.engineeringwithspringboot.showcase.uber.city.people;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.city.support.App;
import com.engineeringwithspringboot.showcase.uber.city.support.FakeKerbline;
import com.engineeringwithspringboot.showcase.uber.city.support.FakeKerbline.Reply;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

/** The city's start: the people are introduced and old rides are finished, however long Kerbline takes. */
@ExtendWith(OutputCaptureExtension.class)
class OpeningTest {

    private final FakeKerbline kerbline = new FakeKerbline();

    @AfterEach
    void close() {
        kerbline.close();
    }

    @Test
    void thePeopleAreTheContracts() throws IOException {
        var listed = Pattern.compile("^\\| `([a-z]+)` \\| ([A-Z][a-z]+) \\| (rider|driver|dispatcher)[^|]* \\| ([^|]+) \\| ([^|]+) \\| [–0-9] \\|$", Pattern.MULTILINE)
                .matcher(Files.readString(Path.of("../contracts/README.md"))).results()
                .map(m -> new Person(m.group(1), m.group(2), Person.Role.valueOf(m.group(3).toUpperCase()), orNull(m.group(4)), orNull(m.group(5)))).toList();
        assertThat(listed).hasSize(7).isEqualTo(People.ALL);
    }

    @Test
    void itTriesUntilEverybodyIsIntroduced() {
        kerbline.instead = request -> Reply.problem(503, "database-unavailable");
        try (var app = new App(kerbline.url())) {
            await().atMost(Duration.ofSeconds(10)).until(() -> kerbline.requests("ada", "PUT", "/api/me").size() >= 2);
            assertThat(app.city().get("ready").asBoolean()).isFalse();
            assertThat(app.sendDrivers(1, 0, 20).code()).as("not before it is ready").isEqualTo("busy");

            kerbline.instead = request -> null;
            app.ready();
        }
        assertThat(kerbline.people.keySet()).containsExactlyInAnyOrder("ada", "ben", "cas", "dee", "eli", "finn", "gwen");
        assertThat(kerbline.people.get("dee")).isEqualTo(JsonMapper.shared().readTree("""
                {"name": "Dee", "car": "Blue Toyota Corolla", "plate": "KRB 104"}"""));
        assertThat(kerbline.people.get("gwen")).isEqualTo(JsonMapper.shared().readTree("{\"name\": \"Gwen\"}"));
    }

    /** The city has forgotten who was driving whom, and those riders would wait for ever. */
    @Test
    void ridesFromBeforeAreFinished() {
        for (var id : new String[] {"sim-3", "sim-199", "sim-7"}) {
            kerbline.people.put(id, JsonMapper.shared().createObjectNode().put("car", "Grey Toyota Corolla"));
        }
        var matched = kerbline.ride("sim-3", "MATCHED");
        var pickedUp = kerbline.ride("sim-199", "PICKED_UP");
        kerbline.instead = request -> request.is("POST", ".*/complete") && kerbline.requests(".*", "POST", ".*/complete").size() < 3 ? Reply.NONE : null;
        try (var app = new App(kerbline.url()).ready()) {
            assertThat(matched.status).isEqualTo("COMPLETED");
            assertThat(pickedUp.status).isEqualTo("COMPLETED");
            assertThat(app.city().get("drivers").toString()).isEqualTo("{\"onDuty\":0,\"silent\":0,\"onRide\":0}");
        }
        assertThat(kerbline.requests("sim-199", "POST", ".*/pickup")).isEmpty();
        assertThat(kerbline.requests("dee", ".*", "/api/driver")).as("hers is her own business").isEmpty();
    }

    /** Somebody has introduced them as what they aren't, for good: the city opens without them, and says so once. */
    @Test
    void whoIsRefusedForGoodDoesNotKeepTheCityClosed(CapturedOutput log) {
        kerbline.people.put("sim-5", JsonMapper.shared().createObjectNode().put("name", "Mallory"));
        kerbline.people.put("ada", JsonMapper.shared().createObjectNode().put("name", "Ada").put("car", "A car").put("plate", "X"));
        try (var app = new App(kerbline.url()).ready()) {
            assertThat(log.getAll().lines().filter(line -> line.contains(" WARN "))).hasSize(2)
                    .anySatisfy(line -> assertThat(line).contains("sim-5", "drivers-only"))
                    .anySatisfy(line -> assertThat(line).contains("ada", "invalid-request"));
            assertThat(kerbline.people).as("the others").containsKeys("ben", "cas", "dee", "eli", "finn", "gwen");

            assertThat(app.sendDrivers(10, 0, 20).body().at("/drivers/onDuty").asInt()).isEqualTo(10);
            assertThat(kerbline.pings("sim-5")).as("a rider isn't on duty").isEmpty();
            assertThat(kerbline.pings("sim-10")).as("the next number is, instead").isNotEmpty();
        }
    }

    /** The same while the city is open: they aren't asked again and again, and their number isn't used any more. */
    @Test
    void aSimWhoHasBecomeARiderStaysAtHome(CapturedOutput log) {
        try (var app = new App(kerbline.url()).ready()) {
            kerbline.people.put("sim-0", JsonMapper.shared().createObjectNode().put("name", "Mallory"));
            assertThat(app.sendDrivers(2, 0, 20).body().at("/drivers/onDuty").asInt()).isEqualTo(1);
            assertThat(app.sendDrivers(1, 0, 20).body().at("/drivers/onDuty").asInt()).isEqualTo(2);
            assertThat(kerbline.requests("sim-0", "PUT", "/api/me")).hasSize(1);
            assertThat(kerbline.pings("sim-0")).isEmpty();
            assertThat(log.getAll().lines().filter(line -> line.contains(" WARN "))).singleElement().asString().contains("sim-0");
        }
    }

    private static String orNull(String cell) {
        return cell.equals("–") ? null : cell;
    }
}
