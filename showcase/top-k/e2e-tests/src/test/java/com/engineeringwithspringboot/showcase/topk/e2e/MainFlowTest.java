package com.engineeringwithspringboot.showcase.topk.e2e;

import static com.engineeringwithspringboot.showcase.topk.e2e.Caller.await;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.e2e.Caller.Loan;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/**
 * The main flow once, through every part and both topics: a desk hands loans in, they are on the board, a repeat doesn't count,
 * a late loan is on its day's sheet; then the stand-in's desks lend, lose answers and have their van away, and their books are
 * the board's. What goes wrong on the way is each service's tests' and the journeys' business (qa/).
 */
class MainFlowTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/London");
    private static final Duration COUNTED = Duration.ofSeconds(30);

    @Test
    void fromADeskToTheBoardAndTheBooksAgree() throws Exception {
        try (var dueslip = new Dueslip().start()) {
            var anybody = new Caller(dueslip.url());
            await().atMost(Duration.ofMinutes(1)).pollInterval(Duration.ofMillis(500))
                    .until(() -> anybody.get("/api/system/health").required("status").asString().equals("UP"));
            theServicesOfferWhatTheContractsSay(anybody);
            thePageIsThere(anybody);
            await().atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofMillis(500)).until(() -> anybody.get("/api/demo/desks").required("ready").asBoolean());

            aDeskHandsIn(anybody);
            aLateLoanIsOnItsSheet(anybody);
            theDesksBooksAreTheBoards(anybody);
        }
    }

    /** Every public operation is in its owner's docs, and nothing else is. */
    private static void theServicesOfferWhatTheContractsSay(Caller anybody) throws IOException {
        for (var service : List.of("loan-ingest", "top-titles", "desks", "gateway")) {
            var promised = new TreeSet<String>();
            for (var file : List.of("handing-in", "board", "stand-in")) {
                Map<String, Map<String, Map<String, ?>>> contract = new Yaml().load(Files.readString(Path.of("../contracts/openapi/" + file + ".yaml")));
                contract.get("paths").forEach((path, methods) -> methods.forEach((method, item) -> {
                    if (item instanceof Map<?, ?> operation && service.equals(operation.get("x-service"))) {
                        promised.add(method + " " + path);
                    }
                }));
            }
            var offered = new TreeSet<String>();
            anybody.get("/api/docs/" + service).required("paths").properties().forEach(path ->
                    path.getValue().propertyNames().forEach(method -> offered.add(method + " " + path.getKey())));
            assertThat(offered).as(service).isEqualTo(promised);
        }
    }

    private static void thePageIsThere(Caller anybody) {
        assertThat(anybody.text("/")).contains("<div id=\"root\">");
        assertThat(anybody.get("/api/meta").required("name").asString()).isEqualTo("Dueslip");
    }

    /** Five and three loans, handed in twice under one key: they count once, everywhere, in order. */
    private static void aDeskHandsIn(Caller desk) {
        var first = "e2e-a-" + UUID.randomUUID();
        var second = "e2e-b-" + UUID.randomUUID();
        var loans = new ArrayList<>(Collections.nCopies(3, new Loan(second, Instant.now())));
        loans.addAll(Collections.nCopies(5, new Loan(first, Instant.now())));
        var key = UUID.randomUUID().toString();
        long repeats = desk.get("/api/counting").at("/repeats/requests").asLong();

        var accepted = Caller.read(accepted(desk, "qa-1", key, loans));
        assertThat(accepted.required("accepted").asInt()).isEqualTo(8);
        var again = Caller.read(accepted(desk, "qa-1", key, loans));

        for (var window : List.of("last-60-minutes", "ever")) {
            var board = counted(desk, window, again);
            assertThat(loans(board, first)).as(window).isEqualTo(5);
            assertThat(loans(board, second)).as(window).isEqualTo(3);
            var order = board.required("titles").valueStream().map(row -> row.required("titleId").asString()).toList();
            assertThat(order.indexOf(first)).isLessThan(order.indexOf(second));
        }
        await().atMost(COUNTED).until(() -> desk.get("/api/counting").at("/repeats/requests").asLong() > repeats);          // more than one if an answer was a 503

        var title = desk.get("/v1/titles/" + first);
        assertThat(title.required("title").isNull()).as("not in the catalogue").isTrue();
        assertThat(title.required("windows").valueStream().filter(w -> w.required("window").asString().equals("ever")).findFirst().orElseThrow()
                .required("loans").asInt()).isEqualTo(5);
        assertThat(desk.get("/v1/titles/hw-0001").required("title").asString()).as("in the catalogue").isNotBlank();

        assertThat(desk.handIn("nobody.", "k", loans).statusCode()).as("no desk's pass").isEqualTo(401);
        var tooOld = desk.handIn("qa-1", "too-old", List.of(new Loan(first, Instant.now()), new Loan(first, Instant.now().minus(Duration.ofDays(8)))));
        assertThat(tooOld.statusCode()).isEqualTo(422);
        assertThat(tooOld.body()).contains("\"code\":\"too-old\"", "\"refused\":[1]");
    }

    /** Lent yesterday at noon, handed in now. */
    private static void aLateLoanIsOnItsSheet(Caller desk) {
        var late = "e2e-late-" + UUID.randomUUID();
        var noon = ZonedDateTime.now(ZONE).minusDays(1).with(LocalTime.NOON);
        var address = "/v1/sheets/day/" + noon.toLocalDate();
        var before = desk.get(address);

        var accepted = Caller.read(accepted(desk, "qa-2", UUID.randomUUID().toString(), Collections.nCopies(400, new Loan(late, noon.toInstant()))));
        counted(desk, "ever", accepted);

        await().atMost(COUNTED).untilAsserted(() -> {
            var sheet = desk.get(address);
            assertThat(sheet.required("loans").asLong() - before.required("loans").asLong()).isEqualTo(400);
            assertThat(sheet.required("cameInLater").asLong() - before.required("cameInLater").asLong()).isEqualTo(400);
            assertThat(sheet.required("status").asString()).isEqualTo("open");
            assertThat(loans(sheet, late)).isEqualTo(400);
        });
        assertThat(desk.text(address + "/csv")).startsWith("rank,titleId,title,author,loans\r\n").contains("," + late + ",,,400\r\n");
        assertThat(desk.get("/v1/sheets").required("sheets")).hasSize(34);
        assertThat(loans(desk.get("/v1/board/last-60-minutes?limit=1000"), late)).as("not of the last hour").isZero();
    }

    /** The desks lend for a while, with lost answers and the van away, and then the books are compared title by title. */
    private static void theDesksBooksAreTheBoards(Caller anybody) {
        anybody.press("PUT", "van", Map.of("outOfReach", true));
        anybody.press("POST", "lost-answers", Map.of("count", 5));
        anybody.press("PUT", "lending", Map.of("loansPerSecond", 500));
        await().atMost(COUNTED).until(() -> {
            var standing = anybody.get("/api/demo/desks");
            return standing.at("/loans/handedIn").asInt() > 32_000 && standing.at("/requests/repeated").asInt() >= 5
                    && standing.at("/van/loansOnBoard").asInt() > 0;
        });
        anybody.press("PUT", "van", Map.of("outOfReach", false));
        anybody.press("PUT", "lending", Map.of("loansPerSecond", 0));
        await().atMost(COUNTED).until(() -> anybody.get("/api/demo/desks").at("/loans/toHandIn").asInt() == 0);

        anybody.press("POST", "comparison", null);
        await().atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofMillis(500))
                .until(() -> !anybody.get("/api/demo/desks").at("/comparison/status").asString().equals("running"));

        var standing = anybody.get("/api/demo/desks");
        var comparison = standing.required("comparison");
        assertThat(comparison.required("status").asString()).as(comparison.toString()).isEqualTo("done");
        assertThat(comparison.required("toHandIn").asInt()).isZero();
        assertThat(comparison.required("windows")).hasSize(3).allSatisfy(window -> {
            assertThat(window.required("differ").asInt()).as(window.toString()).isZero();
            assertThat(window.required("handedIn")).isEqualTo(window.required("counted"));
        });
        var ever = comparison.at("/windows/0");
        assertThat(ever.required("titlesCompared").asInt()).isEqualTo(600);
        assertThat(ever.required("counted").asLong()).as("the opening figures and every loan").isEqualTo(278_673 + standing.at("/loans/handedIn").asLong());
    }

    private static HttpResponse<String> accepted(Caller desk, String deskId, String key, List<Loan> loans) {
        var answer = desk.handIn(deskId, key, loans);
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(202);
        return answer;
    }

    /** The first board that has counted everything up to this 202. */
    private static JsonNode counted(Caller anybody, String window, JsonNode accepted) {
        var at = Instant.parse(accepted.required("acceptedAt").asString());
        return await().atMost(COUNTED).until(() -> anybody.get("/v1/board/" + window + "?limit=1000"),
                board -> Instant.parse(board.required("countedUpTo").asString()).isAfter(at));
    }

    /** What a list says of a title; 0 if it isn't there. */
    private static long loans(JsonNode list, String titleId) {
        return list.required("titles").valueStream().filter(row -> row.required("titleId").asString().equals(titleId))
                .mapToLong(row -> row.required("loans").asLong()).findFirst().orElse(0);
    }
}
