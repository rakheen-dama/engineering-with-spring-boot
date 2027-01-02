package com.engineeringwithspringboot.showcase.instagram.contracts;

import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.FOLDER;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.SERVICES;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.all;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.apiSchema;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.errors;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.fileSchema;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.json;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.paths;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.read;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.section;
import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The contracts as files: they parse, their examples fit, and what is said twice is said alike. Code and compose: {@link SkeletonTest}. */
class ContractsTest {

    @ParameterizedTest
    @CsvSource({"public-api, 20, x-role", "internal-api, 13, x-caller"})
    void openApiParsesAndEveryOperationHasAnOwner(String file, int operations, String who) {
        var options = new ParseOptions();
        options.setResolve(true);
        var result = new OpenAPIV3Parser().readLocation(FOLDER.resolve("openapi/" + file + ".yaml").toAbsolutePath().toString(), null, options);

        assertThat(result.getMessages()).isNullOrEmpty();
        var ids = new TreeSet<String>();
        result.getOpenAPI().getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            var where = method + " " + path;
            assertThat(operation.getOperationId()).as("operationId of %s", where).isNotBlank();
            assertThat(ids.add(operation.getOperationId())).as("operationId of %s is its own", where).isTrue();
            assertThat(operation.getExtensions()).as(where).containsKeys("x-service", who);
            assertThat(SERVICES).as(where).contains((String) operation.getExtensions().get("x-service"));
            if (who.equals("x-role")) {
                assertThat(operation.getExtensions().get(who)).as("x-role of %s", where).isIn("anyone", "person", "owner");
                assertThat(operation.getSecurity() != null && operation.getSecurity().isEmpty()).as("no sign-in for %s", where)
                        .isEqualTo(operation.getExtensions().get(who).equals("anyone"));
                assertThat(path).startsWith("/api/");
            } else {
                assertThat(operation.getExtensions().get(who)).as("x-caller of %s", where).isIn("feed-service", "processing-service", "storage");
                assertThat(path).as("never routed").doesNotStartWith("/api");
            }
        }));
        assertThat(ids).hasSize(operations);
    }

    /** "Who owns what" names every path with the service the OpenAPI file gives it, and no path that isn't there. */
    @Test
    void theTableOfOwnersIsTheOpenApiFiles() throws IOException {
        var listed = new TreeMap<String, String>();
        for (var row : all("^\\| (`/api[^|]*) \\| ([^|]+) \\|", section("README.md", "## Who owns what"))) {
            all("`(/api/[^`]*)`", row.group(1)).stream().map(m -> m.group(1)).filter(path -> !path.startsWith("/api/docs"))
                    .forEach(path -> listed.put(path, row.group(2).strip().replace("the gateway itself", "gateway")));
        }
        var owners = new TreeMap<String, String>();
        paths("public-api").forEach((path, item) -> operations(item).forEach(op -> owners.put(path, op.get("x-service").toString())));
        assertThat(listed).isEqualTo(owners);
    }

    @ParameterizedTest
    @CsvSource({"post-created, post-created", "fanout-chunk, fanout-chunk", "followed, follow-changed", "unfollowed, follow-changed", "second-look, follow-changed",
            "storage-event, storage-event", "ready-photo, ready", "ready-video, ready"})
    void messagesFitTheirSchemas(String example, String schema) throws IOException {
        assertThat(errors(fileSchema(schema), read("examples/" + example + ".json"))).isEmpty();
    }

    @Test
    void theSchemasRefuseWhatTheyShould() throws IOException {
        assertThat(errors(fileSchema("post-created"), read("examples/post-created.json").replace("-7b1e-", "-4b1e-"))).as("an id without a time").isNotEmpty();
        assertThat(errors(fileSchema("post-created"), "{\"authorId\": \"ben\"}")).isNotEmpty();
        assertThat(errors(fileSchema("fanout-chunk"), read("examples/fanout-chunk.json").replace("\"ana\",", "").replace("\"cleo\"", ""))).as("for nobody").isNotEmpty();
        assertThat(errors(fileSchema("follow-changed"), read("examples/second-look.json").replace("unfollowed", "followed"))).as("a second look after a follow").isNotEmpty();
        assertThat(errors(fileSchema("follow-changed"), read("examples/followed.json").replace("followed", "blocked"))).isNotEmpty();
        assertThat(errors(fileSchema("follow-changed"), read("examples/followed.json").replace("{", "{\"since\": 1, "))).as("a field that came later").isEmpty();
        var ready = read("examples/ready-photo.json");
        assertThat(errors(fileSchema("ready"), ready.replace("320.webp", "../320.webp"))).as("a way out of the folder").isNotEmpty();
        assertThat(errors(fileSchema("ready"), ready.replace("image/webp;base64,", "image/webp;base64," + "A".repeat(1_000)))).as("a preview over 1 KB").isNotEmpty();
        assertThat(errors(fileSchema("ready"), ready.replace("{\n  \"media\"", "{ \"caption\": \"mine\",\n  \"media\""))).as("the caption is the draft's").isNotEmpty();
        assertThat(errors(fileSchema("storage-event"), read("examples/storage-event.json").replace("\"halfstop\"", "\"clips\""))).as("another bucket").isNotEmpty();
    }

    @ParameterizedTest
    @CsvSource({"public-api, post-photo, Post", "public-api, post-video, Post", "public-api, feed, Feed", "public-api, feed-partial, Feed", "public-api, newest, Newest",
            "public-api, person, Person", "public-api, new-draft, NewDraft", "public-api, draft-uploading, Draft", "public-api, draft-posted, Draft",
            "public-api, draft-refused, Draft", "public-api, upload, Upload", "public-api, steps, Steps", "public-api, steps-trouble, Steps",
            "public-api, parts-missing, Problem", "internal-api, draft-closed, Problem", "internal-api, start-yes, Start", "internal-api, start-no, Start",
            "internal-api, refused, Refused"})
    void examplesFitTheApi(String api, String example, String schema) throws IOException {
        assertThat(errors(apiSchema(api, schema), read("examples/" + example + ".json"))).isEmpty();
    }

    @Test
    void theApiRefusesWhatItShould() throws IOException {
        var announced = read("examples/new-draft.json");
        assertThat(errors(apiSchema("public-api", "NewDraft"), announced.replace("{", "{\"postId\": \"019b7e6a-3c40-7b1e-9f02-5d8c1a7e4f31\", "))).as("the sender names the post").isNotEmpty();
        assertThat(errors(apiSchema("public-api", "NewDraft"), announced.replace("\"video\"", "\"story\""))).isNotEmpty();
        assertThat(errors(apiSchema("public-api", "NewDraft"), announced.replace("Ferry coming in", "x".repeat(2_001)))).isNotEmpty();
        assertThat(errors(apiSchema("public-api", "Draft"), read("examples/draft-posted.json").replace("\"posted\"", "\"discarded\""))).as("nobody is shown a discarded draft").isNotEmpty();
        assertThat(errors(apiSchema("internal-api", "Start"), read("examples/start-yes.json").replace("true", "false"))).as("no, without a reason").isNotEmpty();
        assertThat(errors(apiSchema("internal-api", "Refused"), read("examples/refused.json").replace("too-long", "ugly"))).isNotEmpty();
    }

    /** Every file is used by a test, so none goes stale unseen. */
    @Test
    void everyExampleIsMentioned() throws IOException {
        var tests = Files.readString(Path.of("src/contractsTest/java/com/engineeringwithspringboot/showcase/instagram/contracts/ContractsTest.java"));
        try (var files = Files.list(FOLDER.resolve("examples"))) {
            assertThat(files.map(f -> f.getFileName().toString().replace(".json", ""))).isNotEmpty()
                    .allSatisfy(name -> assertThat(tests).containsPattern("[\" ]" + name + ","));
        }
    }

    // ── What is said in more than one place ──

    /** Every code in the OpenAPI files, the pages, the vectors and the examples is in the table, with its status. */
    @Test
    void everyErrorCodeIsInTheTable() throws IOException {
        var listed = errorTable();
        assertThat(listed).hasSize(26);
        for (var file : List.of("openapi/public-api.yaml", "openapi/internal-api.yaml", "drafts.md", "feeds.md", "media.md", "events.md", "dynamodb.md", "README.md")) {
            all("\\b([45]\\d\\d) (?:\\()?`([a-z]+(?:-[a-z]+)*)`", read(file))
                    .forEach(m -> assertThat(listed).as(file).containsEntry(m.group(2), Integer.valueOf(m.group(1))));
        }
        for (var example : List.of("parts-missing", "draft-closed")) {
            var problem = json("examples/" + example + ".json");
            assertThat(listed).containsEntry(problem.get("code").asString(), problem.get("status").asInt());
            assertThat(read("README.md")).contains("| " + problem.get("detail").asString());
        }
        json("vectors/drafts.json").get("cases").forEach(c -> {
            if (!c.get("code").isNull()) {
                assertThat(listed).containsEntry(c.get("code").asString(), c.get("answer").asInt());
            }
        });
    }

    /** Every internal path has a token of its caller's in the table that opens it. */
    @Test
    void everyInternalPathIsOpenedByItsCallersToken() throws IOException {
        var opens = new TreeMap<String, String>();
        for (var row : all("^\\| `([A-Z]+)_[A-Z_]*TOKEN` \\| ([a-z-]+) \\| (.+) \\|$", section("README.md", "## Caller tokens"))) {
            all("`(/[^`]+)`", row.group(3)).forEach(path -> opens.put(row.group(2) + " " + path.group(1), row.group(1).toLowerCase()));
        }
        assertThat(opens).hasSize(13);
        paths("internal-api").forEach((path, item) -> operations(item).forEach(op ->
                assertThat(opens.entrySet().stream().filter(e -> (op.get("x-service") + " " + path).startsWith(e.getKey())).toList()).as(path)
                        .singleElement().satisfies(e -> assertThat(op.get("x-caller").toString()).startsWith(e.getValue()))));
    }

    /** The eight statuses: the page's table, the moves, the vectors; the API shows all but the two nobody sees. */
    @Test
    void theStatusesAreTheSameEverywhere() throws IOException {
        var statuses = firstCells(section("drafts.md", "## Statuses"));
        assertThat(statuses).containsExactlyInAnyOrder("opening", "uploading", "finishing", "uploaded", "processing", "posted", "refused", "discarded");

        assertThat(strings(api("public-api").at("/components/schemas/DraftStatus/enum")))
                .containsExactlyElementsOf(statuses.stream().filter(s -> !s.equals("opening") && !s.equals("discarded")).toList());
        assertThat(strings(api("internal-api").at("/components/schemas/Problem/properties/draftStatus/enum"))).containsExactlyElementsOf(statuses);

        var moves = new TreeMap<String, List<String>>();
        json("vectors/drafts.json").get("cases").forEach(c -> {
            moves.computeIfAbsent(c.get("move").asString(), m -> new ArrayList<>()).add(c.get("status").asString());
            assertThat(statuses).contains(c.get("becomes").asString());
        });
        assertThat(moves).containsOnlyKeys("announce-again", "finish", "discard", "addresses", "start", "ready", "refuse")
                .allSatisfy((move, from) -> assertThat(from).as(move).containsExactlyElementsOf(statuses));
    }

    /** Closed stays closed: of all moves only discarding leads out of a refusal, and none out of a post. */
    @Test
    void nothingLeadsOutOfAPost() throws IOException {
        json("vectors/drafts.json").get("cases").forEach(c -> {
            var status = c.get("status").asString();
            if (status.equals("posted") || status.equals("discarded") || status.equals("refused") && !c.get("move").asString().equals("discard")) {
                assertThat(c.get("becomes").asString()).as(c.toString()).isEqualTo(status);
            }
            if (c.get("becomes").asString().equals("posted") && !status.equals("posted")) {
                assertThat(c.get("move").asString() + " " + status).as("the only way to a post").isEqualTo("ready processing");
            }
        });
    }

    @Test
    void theReasonsForARefusalAreTheSameEverywhere() throws IOException {
        var reasons = new ArrayList<String>();
        for (var row : all("^\\| `([a-z-]+)` \\| (photo|video|both) \\| ([^|]+) \\|$", section("media.md", "### Why a file is refused"))) {
            if (!reasons.contains(row.group(1))) {
                reasons.add(row.group(1));
            }
            assertThat(row.group(3)).as(row.group(1)).hasSizeLessThanOrEqualTo(200);
        }
        assertThat(reasons).hasSize(9);
        assertThat(strings(api("public-api").at("/components/schemas/RefusalReason/enum"))).containsExactlyElementsOf(reasons);
        assertThat(strings(api("internal-api").at("/components/schemas/Refused/properties/reason/enum"))).containsExactlyElementsOf(reasons);
        assertThat(section("media.md", "### Why a file is refused")).contains(json("examples/refused.json").get("text").asString());
    }

    /** Each fact in an example is one the README knows. */
    @Test
    void factsAreListed() throws IOException {
        var known = firstCells(section("README.md", "## Facts"));
        assertThat(known).hasSize(12);
        try (var files = Files.list(FOLDER.resolve("examples"))) {
            for (var file : files.toList()) {
                json("examples/" + file.getFileName()).path("facts").forEach(f -> assertThat(known).as(file.toString()).contains(f.get("key").asString()));
            }
        }
    }

    /** What `ready` reports, and the post that readers see, are one and the same. */
    @Test
    void thePostShowsWhatWasReported() throws IOException {
        for (var kind : List.of("photo", "video")) {
            var post = json("examples/post-" + kind + ".json");
            var media = json("examples/ready-" + kind + ".json").get("media");
            assertThat(post.get("preview")).isEqualTo(media.get("preview"));
            assertThat(List.of(post.get("width"), post.get("height"))).isEqualTo(List.of(media.get("width"), media.get("height")));
            for (int i = 0; i < media.get("pictures").size(); i++) {
                assertThat(post.at("/pictures/" + i + "/webpUrl").asString()).matches("http://localhost:31140/media/[0-9a-f-]{36}/" + media.at("/pictures/" + i + "/webp").asString());
                assertThat(post.at("/pictures/" + i + "/jpegUrl").asString()).endsWith("/" + media.at("/pictures/" + i + "/jpeg").asString());
            }
            assertThat(post.get("video").isNull()).isEqualTo(media.get("video").isNull()).isEqualTo(kind.equals("photo"));
        }
    }

    /** Every gap of PLAN.md, and every new thing, has its row, and what the row points to is there. */
    @Test
    void everyGapHasItsPlace() throws IOException {
        var plan = Files.readString(Path.of("../PLAN.md"));
        var gaps = plan.substring(plan.indexOf("## Gaps to close"), plan.indexOf("## Shape"));
        var news = plan.substring(plan.indexOf("## New here"), plan.indexOf("## Gaps to close"));
        var rows = all("^\\| (\\d+) \\| [^|]+ \\| (.+) \\|$", section("README.md", "## Where each gap is closed"));
        assertThat(all("^\\d+\\. ", gaps)).hasSize(7);
        assertThat(all("^\\d+\\. ", news)).hasSize(4);
        assertThat(rows.stream().map(r -> r.group(1))).containsExactly("1", "2", "3", "4", "5", "6", "7", "1", "2", "3", "4");
        for (var row : rows) {
            for (var place : all("(?:`([a-z]+\\.md)`, )?\"([^\"]+)\"", row.group(2))) {
                var file = place.group(1) == null ? "README.md" : place.group(1);
                assertThat(read(file)).as("gap %s", row.group(1)).containsPattern("(?m)^##+ " + java.util.regex.Pattern.quote(place.group(2)) + "$");
            }
        }
    }

    /** References from page to page: `file.md`, "Heading". */
    @Test
    void everyReferenceLeadsSomewhere() throws IOException {
        int found = 0;
        for (var file : List.of("README.md", "drafts.md", "feeds.md", "media.md", "events.md", "dynamodb.md", "redis.md", "openapi/public-api.yaml", "openapi/internal-api.yaml")) {
            for (var place : all("(?<!/)\\b([a-zA-Z]+\\.md)`?, \\\\?\"([^\"\\\\]+)\\\\?\"", read(file))) {
                if (Files.exists(FOLDER.resolve(place.group(1)))) {
                    found++;
                    assertThat(read(place.group(1))).as("%s names it", file).containsPattern("(?m)^##+ " + java.util.regex.Pattern.quote(place.group(2)) + "$");
                }
            }
        }
        assertThat(found).isGreaterThan(20);
    }

    /** The sums in ACCEPTANCE.md stay under their limits. */
    @Test
    void theLimitsAddUp() throws IOException {
        var page = Files.readString(Path.of("../ACCEPTANCE.md"));
        int compared = 0;
        for (var row : all("^\\| J[^|]*?, (?:through the API, )?(?:back in )?(\\d+) (s|min) \\|[^|]+\\| \\**([0-9.]+) s\\** \\|$", page)) {
            double limit = Double.parseDouble(row.group(1)) * (row.group(2).equals("min") ? 60 : 1);
            assertThat(Double.parseDouble(row.group(3))).as(row.group()).isLessThan(limit);
            compared++;
        }
        assertThat(compared).isEqualTo(12);
        assertThat(all("^\\*\\*J(\\d)\\.", page).stream().map(m -> m.group(1))).containsExactly("1", "2", "3", "4", "5", "6", "7", "8");
    }

    private static Map<String, Integer> errorTable() throws IOException {
        var listed = new TreeMap<String, Integer>();
        for (var row : all("^\\| `([a-z-]+)` \\| ([45]\\d\\d) \\| ([^|]+) \\| [A-Z][^|]+\\|", section("README.md", "## Error codes"))) {
            assertThat(listed.put(row.group(1), Integer.valueOf(row.group(2)))).as("%s is listed once", row.group(1)).isNull();
            assertThat(row.group(3).split(", ")).as(row.group(1)).allSatisfy(from ->
                    assertThat(from.equals("any") || from.equals("services") || SERVICES.contains(from)).as(from).isTrue());
        }
        return listed;
    }

    private static List<String> firstCells(String section) {
        return all("^\\| `([a-z-]+)` \\|", section).stream().map(m -> m.group(1)).toList();
    }

    private static tools.jackson.databind.JsonNode api(String file) throws IOException {
        return Contracts.JSON.valueToTree(new org.yaml.snakeyaml.Yaml().load(read("openapi/" + file + ".yaml")));
    }

    private static List<String> strings(tools.jackson.databind.JsonNode array) {
        var strings = new ArrayList<String>();
        array.forEach(s -> strings.add(s.asString()));
        return strings;
    }

    private static List<Map<?, ?>> operations(Map<String, Object> item) {
        var operations = new ArrayList<Map<?, ?>>();
        item.values().forEach(o -> {
            if (o instanceof Map<?, ?> operation && operation.containsKey("x-service")) {
                operations.add(operation);
            }
        });
        return operations;
    }
}
