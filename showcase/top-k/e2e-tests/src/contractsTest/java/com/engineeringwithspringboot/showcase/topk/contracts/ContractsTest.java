package com.engineeringwithspringboot.showcase.topk.contracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The contracts as files: they parse, their examples fit, and the tables in README.md say what the services' code, config
 * and compose.yaml say. The vectors are checked in {@link VectorsTest}.
 */
class ContractsTest {

    private static final Path CONTRACTS = Path.of("../contracts");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> APIS = List.of("handing-in", "board", "stand-in");
    private static final List<String> SERVICES = List.of("gateway", "loan-ingest", "loan-counter", "top-titles", "desks");
    private static final Map<String, Integer> PORTS =
            Map.of("gateway", 31100, "loan-ingest", 31101, "loan-counter", 31102, "top-titles", 31103, "desks", 31140);

    @ParameterizedTest
    @CsvSource({"handing-in, 1", "board, 8", "stand-in, 6"})
    void openApiParsesAndEveryOperationHasAnOwner(String file, int operations) {
        var options = new ParseOptions();
        options.setResolve(true);
        var result = new OpenAPIV3Parser()
                .readLocation(CONTRACTS.resolve("openapi/" + file + ".yaml").toAbsolutePath().toString(), null, options);

        assertThat(result.getMessages()).isNullOrEmpty();
        var ids = new TreeSet<String>();
        result.getOpenAPI().getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            var where = method + " " + path;
            assertThat(operation.getOperationId()).as("operationId of %s", where).isNotBlank();
            assertThat(ids.add(operation.getOperationId())).as("operationId of %s is its own", where).isTrue();
            assertThat(operation.getExtensions()).as(where).containsKeys("x-service", "x-role");
            assertThat(SERVICES).as(where).contains((String) operation.getExtensions().get("x-service"));
            assertThat(operation.getExtensions().get("x-role")).as(where).isIn("anyone", "desk", "operator");
        }));
        assertThat(ids).hasSize(operations);
    }

    /** "Who owns what" names every path with the service its OpenAPI file gives it, and no path that isn't there. */
    @Test
    void theTableOfOwnersIsTheOpenApiFiles() throws IOException {
        var listed = new TreeMap<String, String>();
        for (var line : section("## Who owns what", "| Data | Owner |").lines().filter(l -> l.startsWith("| `/")).toList()) {
            var cells = line.split("\\|");
            Pattern.compile("`(/(?:api|v1)/[^`]*)`").matcher(cells[1]).results().map(m -> m.group(1))
                    .filter(path -> !path.startsWith("/api/docs"))
                    .forEach(path -> listed.put(path, cells[2].strip().replace("the gateway itself", "gateway")));
        }
        assertThat(listed).isEqualTo(owners());
    }

    /** Every path is opened to the gateway by one row of "Caller tokens", with the service that owns it. */
    @Test
    void everyPathIsOpenedByItsCallersToken() throws IOException {
        var opens = new TreeMap<String, String>();
        Pattern.compile("^\\| `[A-Z_]+_TOKEN` \\| ([a-z-]+) \\| (.+) \\|$", Pattern.MULTILINE).matcher(read("README.md")).results()
                .forEach(m -> Pattern.compile("`([^`]+)`").matcher(m.group(2)).results().filter(p -> !p.group(1).equals("/v3/api-docs"))
                        .forEach(path -> opens.put(path.group(1), m.group(1))));
        owners().forEach((path, service) -> {
            if (!service.equals("gateway")) {
                assertThat(opens.entrySet().stream().filter(e -> path.equals(e.getKey()) || path.startsWith(e.getKey() + "/")))
                        .as(path).singleElement().satisfies(e -> assertThat(e.getValue()).isEqualTo(service));
            }
        });
    }

    @ParameterizedTest
    @CsvSource({"loan-event, loan", "loan-headers, loan-headers", "board-record, board", "board-ever-record, board", "sheet-record, sheet",
            "sheets-record, sheets", "counting-record, counting"})
    void recordsFitTheirSchemas(String example, String schema) throws IOException {
        assertThat(errors(event(schema), read("examples/" + example + ".json"))).isEmpty();
    }

    @Test
    void theEventSchemasRefuseWhatTheyShould() throws IOException {
        assertThat(errors(event("loan"), with("loan-event", "borrower", "Ada"))).as("who borrowed it").isNotEmpty();
        assertThat(errors(event("loan"), with("loan-event", "loanedAt", "2026-12-30T13:58:20Z"))).as("without milliseconds").isNotEmpty();
        assertThat(errors(event("loan"), with("loan-event", "titleId", ".hidden"))).isNotEmpty();
        assertThat(errors(event("loan-headers"), with("loan-headers", "request-key", "desk-01:k"))).as("a key without its fingerprint").isNotEmpty();
        assertThat(errors(event("board"), with("board-ever-record", "window", "today"))).as("today without a start").isNotEmpty();
        assertThat(errors(event("board"), with("board-record", "window", "ever"))).as("ever with a start").isNotEmpty();
        assertThat(errors(event("sheet"), with("sheet-record", "id", "2026-12"))).as("a day by a month's id").isNotEmpty();
        assertThat(errors(event("sheet"), with("sheet-record", "status", "closed"))).isNotEmpty();
        assertThat(errors(event("sheets"), read("examples/sheets-record.json").replace("2026-12-30T13Z", "2026-12-30"))).isNotEmpty();
    }

    @ParameterizedTest
    @CsvSource({"handing-in, loans-request, Loans", "handing-in, loans-accepted, Accepted", "handing-in, too-old, Problem", "handing-in, not-recorded, Problem",
            "board, board, Board", "board, sheets, Sheets", "board, sheet, Sheet", "board, title, Title", "board, counting, Counting", "board, figures-unavailable, Problem",
            "stand-in, stand-in, Desks"})
    void examplesFitTheApi(String file, String example, String schema) throws IOException {
        assertThat(errors(api(file, schema), read("examples/" + example + ".json"))).isEmpty();
    }

    @Test
    void theApiRefusesWhatItShould() throws IOException {
        var loans = api("handing-in", "Loans");
        assertThat(errors(loans, "{\"loans\": []}")).isNotEmpty();
        assertThat(errors(loans, request(500))).isEmpty();
        assertThat(errors(loans, request(501))).isNotEmpty();
        assertThat(errors(loans, read("examples/loans-request.json").replace("\"loanedAt\"", "\"borrower\": \"Ada\", \"loanedAt\""))).isNotEmpty();
        assertThat(errors(loans, "{\"loans\": [{\"titleId\": \"hw-0001\"}]}")).as("without a time").isNotEmpty();
        assertThat(errors(api("board", "Row"), "{\"rank\": 1, \"titleId\": \"a\", \"title\": null, \"author\": null, \"loans\": 1, \"shard\": 2}"))
                .as("says which shard").isNotEmpty();
        assertThat(errors(api("stand-in", "Lending"), "{\"loansPerSecond\": 2001}")).isNotEmpty();
        assertThat(errors(api("stand-in", "LostAnswers"), "{\"count\": 0}")).isNotEmpty();
    }

    /** 500 loans of the longest ids and times fit into the 64 KB that a request may have. */
    @Test
    void theLargestRequestFits() {
        var loan = "{\"titleId\":\"" + "x".repeat(64) + "\",\"loanedAt\":\"2026-12-30T13:58:20.123456789+01:00\"}";
        assertThat("{\"loans\":[]}".length() + 500 * loan.length() + 499).isLessThanOrEqualTo(65_536);
    }

    /** An answer is the record that was published, and what top-titles adds to it. */
    @Test
    void answersCarryTheRecord() throws IOException {
        for (var pair : Map.of("board-record", "board", "sheets-record", "sheets", "counting-record", "counting").entrySet()) {
            var published = (ObjectNode) JSON.readTree(read("examples/" + pair.getKey() + ".json"));
            var answer = JSON.readTree(read("examples/" + pair.getValue() + ".json"));
            published.remove(List.of("titles", "facts"));
            published.properties().forEach(e -> assertThat(answer.get(e.getKey())).as("%s in %s", e.getKey(), pair.getValue()).isEqualTo(e.getValue()));
        }
    }

    /** Every code in the OpenAPI files, the vectors, the examples and the services is in the table, with its status and text. */
    @Test
    void everyErrorCodeIsInTheTable() throws IOException {
        var listed = new TreeMap<String, Integer>();
        var texts = new TreeMap<String, String>();
        Pattern.compile("^\\| `([a-z-]+)` \\| ([45]\\d\\d) \\| ([a-z-]+) \\| ([A-Z][^|*]+)", Pattern.MULTILINE).matcher(read("README.md")).results().forEach(m -> {
            assertThat(listed.put(m.group(1), Integer.valueOf(m.group(2)))).as("%s is listed once", m.group(1)).isNull();
            assertThat(m.group(3)).as(m.group(1)).matches(from -> from.equals("any") || from.equals("services") || SERVICES.contains(from));
            texts.put(m.group(1), m.group(4).strip());
        });
        assertThat(listed).hasSize(21);

        for (var file : APIS) {
            Pattern.compile("\\b([45]\\d\\d) `([a-z]+-[a-z-]+|busy)`").matcher(read("openapi/" + file + ".yaml")).results()
                    .forEach(m -> assertThat(listed).as(file).containsEntry(m.group(2), Integer.valueOf(m.group(1))));
        }
        for (var example : List.of("too-old", "not-recorded", "figures-unavailable")) {
            var problem = JSON.readTree(read("examples/" + example + ".json"));
            assertThat(listed).containsEntry(problem.get("code").asString(), problem.get("status").asInt());
            assertThat(problem.get("detail").asString()).isEqualTo(texts.get(problem.get("code").asString()));
        }
        for (var vectors : Map.of("handing-in", "times", "passes", "cases").entrySet()) {
            JSON.readTree(read("vectors/" + vectors.getKey() + ".json")).get(vectors.getValue()).forEach(c -> {
                if (!c.get("code").isNull()) {
                    assertThat(listed).containsEntry(c.get("code").asString(), c.get("answer").asInt());
                }
            });
        }

        var constant = Pattern.compile("^\\s+([A-Z_]+)\\(HttpStatus\\.[A-Z_]+,\\s*\"([^\"]+)\"", Pattern.MULTILINE);
        for (var service : SERVICES) {
            var sources = Path.of("..", service, "src/main/java");
            if (!Files.isDirectory(sources)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(sources)) {
                for (var file : files.filter(f -> f.getFileName().toString().equals("Refused.java")).toList()) {
                    constant.matcher(Files.readString(file)).results().forEach(m -> {
                        var code = m.group(1).toLowerCase().replace('_', '-');
                        assertThat(texts).as(file.toString()).containsEntry(code, m.group(2));
                    });
                }
            }
        }
    }

    /** README.md's tokens against each service's {@code callers:}, and against the config of the gateway, which sends them. */
    @Test
    void theTableOfCallerTokensIsWhatTheServicesExpect() throws IOException {
        var listed = new TreeMap<String, String>();
        Pattern.compile("^\\| `([A-Z_]+_TOKEN)` \\| ([a-z-]+) \\|", Pattern.MULTILINE).matcher(read("README.md")).results()
                .forEach(m -> listed.put(m.group(2), "${" + m.group(1) + "}"));
        assertThat(listed).containsOnlyKeys("loan-ingest", "top-titles", "desks");
        for (var service : listed.keySet()) {
            assumeTrue(Files.exists(yaml(service)), service + " has no config yet");
            Map<String, Object> config = new Yaml().load(Files.readString(yaml(service)));
            assertThat(config.get("callers")).as(service).isEqualTo(Map.of("gateway", listed.get(service)));
            assertThat(Files.readString(yaml("gateway"))).contains("token: " + listed.get(service));
        }
    }

    /** The ports of README.md, where each service's config and compose.yaml look for them; every published one on this machine only. */
    @Test
    void portsAreThePlans() throws IOException {
        assertThat(read("README.md")).contains("31100 gateway, 31101 loan-ingest, 31102 loan-counter, 31103 top-titles, 31140 desks",
                "management 31150 to 31154 in the same order");
        for (int i = 0; i < SERVICES.size(); i++) {
            var service = SERVICES.get(i);
            assumeTrue(Files.exists(yaml(service)), service + " has no config yet");
            assertThat(Files.readString(yaml(service))).as(service)
                    .contains("port: ${PORT:" + PORTS.get(service) + "}", "port: ${MANAGEMENT_PORT:" + (31150 + i) + "}");
        }
        assumeTrue(Files.exists(Path.of("../compose.yaml")), "no compose.yaml yet");
        Map<String, Map<String, Map<String, Object>>> compose = new Yaml().load(Files.readString(Path.of("../compose.yaml")));
        compose.get("services").forEach((name, service) -> {
            assertThat(service).as(name).containsKeys("mem_limit", "cpus");
            if (service.get("ports") instanceof List<?> ports) {
                assertThat(ports).as(name).allSatisfy(port -> assertThat(port.toString()).startsWith("127.0.0.1:311"));
            }
        });
        assertThat(compose.get("services").get("desks").get("networks")).as("the desks reach the gateway only").isEqualTo(List.of("outside"));
    }

    /** The two topics are named alike in every service's config. */
    @Test
    void topicsAreNamedAlike() throws IOException {
        assertThat(read("events.md")).contains("| | `loans` | `top-titles.snapshots` |", "| Partitions | 4 | 1 |");
        assumeTrue(Files.exists(yaml("loan-counter")) && Files.exists(yaml("top-titles")), "no config yet");
        assertThat(Files.readString(yaml("loan-counter"))).contains("loans: loans", "snapshots: top-titles.snapshots", "group-id: loan-counter");
        assertThat(Files.readString(yaml("top-titles"))).contains("top-titles.snapshots");
    }

    /** opening.csv is what README.md says, and the catalogue has the same titles. */
    @Test
    void theOpeningFigures() throws IOException {
        var opening = read("data/opening.csv").lines().toList();
        assertThat(opening.getFirst()).isEqualTo("titleId,loans");
        var ids = opening.stream().skip(1).map(l -> l.split(",")[0]).toList();
        var loans = opening.stream().skip(1).mapToLong(l -> Long.parseLong(l.split(",")[1])).summaryStatistics();
        assertThat(ids).hasSize(600).doesNotHaveDuplicates().isSorted().startsWith("hw-0001").endsWith("hw-0600");
        assertThat(read("README.md")).contains("at least %d opening loans, %,d in all".formatted(loans.getMin(), loans.getSum()));
        var catalogue = Path.of("../top-titles/src/main/resources/catalogue.csv");
        if (Files.exists(catalogue)) {
            assertThat(Files.readAllLines(catalogue).stream().skip(1).map(l -> l.substring(0, l.indexOf(',')))).containsExactlyElementsOf(ids);
        }
    }

    /** Every gap of PLAN.md (16, and one more in its decisions) has its row, and what the row points to is there. */
    @Test
    void everyGapHasItsPlace() throws IOException {
        var plan = Files.readString(Path.of("../PLAN.md"));
        var gaps = plan.substring(plan.indexOf("### Gaps in the lesson code"), plan.indexOf("## Services"));
        assertThat(Pattern.compile("^\\d+\\. \\*\\*", Pattern.MULTILINE).matcher(gaps).results().count()).isEqualTo(16);
        assertThat(plan).contains("**Gap 17:");
        var rows = Pattern.compile("^\\| (\\d+) \\| ([^|]+) \\| (.+) \\|$", Pattern.MULTILINE)
                .matcher(section("## Where each gap is closed", "## Names QA relies on")).results().toList();
        assertThat(rows).hasSize(17);
        for (int i = 0; i < rows.size(); i++) {
            assertThat(rows.get(i).group(1)).isEqualTo(String.valueOf(i + 1));
            assertThat(rows.get(i).group(2).split(", ")).as("gap %d", i + 1).allMatch(who -> who.equals("UI") || SERVICES.contains(who));
        }
    }

    /** Wherever a contract points to a section of another one, it is there. */
    @Test
    void everyReferenceLeadsSomewhere() throws IOException {
        try (Stream<Path> files = Files.walk(CONTRACTS)) {
            for (var file : files.filter(f -> f.toString().matches(".*\\.(md|yaml|json)")).toList()) {
                var text = Files.readString(file).replace("\\\"", "\"");
                for (var m : Pattern.compile("`?\\b((?:[a-z]+/)?[a-zA-Z-]+\\.md)`?, \"([A-Z][^\"]+)\"").matcher(text).results().toList()) {
                    assertThat(read(m.group(1)).lines()).as("%s points to %s, \"%s\"", file, m.group(1), m.group(2))
                            .anyMatch(l -> l.equals("## " + m.group(2)) || l.equals("# " + m.group(2)));
                }
                for (var m : Pattern.compile("`((?:vectors|events|examples|openapi|data)/[a-z-]+\\.[a-z.]+)`").matcher(text).results().toList()) {
                    assertThat(CONTRACTS.resolve(m.group(1))).as("%s", file).exists();
                }
            }
        }
    }

    private static Map<String, String> owners() throws IOException {
        var owners = new TreeMap<String, String>();
        for (var file : APIS) {
            Map<String, Map<String, Map<String, Object>>> api = new Yaml().load(read("openapi/" + file + ".yaml"));
            api.get("paths").forEach((path, item) -> item.values().forEach(operation -> {
                if (operation instanceof Map<?, ?> op && op.containsKey("x-service")) {
                    owners.put(path, op.get("x-service").toString());
                }
            }));
        }
        return owners;
    }

    private static Path yaml(String service) {
        return Path.of("..", service, "src/main/resources", service + ".yaml");
    }

    private static String section(String from, String to) throws IOException {
        var readme = read("README.md");
        return readme.substring(readme.indexOf(from), readme.indexOf(to));
    }

    private static String request(int loans) {
        return "{\"loans\": [" + String.join(",", java.util.Collections.nCopies(loans, "{\"titleId\": \"hw-0001\", \"loanedAt\": \"2026-12-30T13:58:20Z\"}")) + "]}";
    }

    private static String with(String example, String field, String value) throws IOException {
        return ((ObjectNode) JSON.readTree(read("examples/" + example + ".json"))).put(field, value).toString();
    }

    private static String event(String name) throws IOException {
        return read("events/" + name + ".schema.json");
    }

    /** One of an OpenAPI file's schemas as a JSON schema of its own: OpenAPI 3.1's are JSON Schema 2020-12. */
    private static String api(String file, String name) throws IOException {
        JsonNode api = JSON.valueToTree(new Yaml().load(read("openapi/" + file + ".yaml")));
        var schema = JSON.createObjectNode().put("$ref", "#/components/schemas/" + name);
        schema.set("components", api.get("components"));
        return schema.toString();
    }

    static List<String> errors(String schema, String json) {
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schema, InputFormat.JSON)
                .validate(json, InputFormat.JSON).stream().map(Object::toString).toList();
    }

    static String read(String file) throws IOException {
        return Files.readString(CONTRACTS.resolve(file));
    }
}
