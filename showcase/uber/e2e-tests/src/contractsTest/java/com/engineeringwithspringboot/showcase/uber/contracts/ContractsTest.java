package com.engineeringwithspringboot.showcase.uber.contracts;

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
import java.util.ArrayList;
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

/**
 * The contracts as files: they parse, their examples fit, and the tables in README.md say what the services' code, config
 * and compose.yaml say. The vectors are checked in {@link VectorsTest}.
 */
class ContractsTest {

    private static final Path CONTRACTS = Path.of("../contracts");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> SERVICES =
            List.of("gateway", "ride-service", "location-service", "matching-service", "city");

    @ParameterizedTest
    @CsvSource({"public-api, 27, x-role", "internal-api, 8, x-caller"})
    void openApiParsesAndEveryOperationHasAnOwner(String file, int operations, String who) {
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
            assertThat(operation.getExtensions()).as(where).containsKeys("x-service", who);
            assertThat(SERVICES).as(where).contains((String) operation.getExtensions().get("x-service"));
            if (who.equals("x-role")) {
                assertThat(operation.getExtensions().get(who)).as("x-role of %s", where)
                        .isIn("anyone", "person", "rider", "driver", "dispatcher");
                assertThat(operation.getSecurity() != null && operation.getSecurity().isEmpty()).as("no sign-in for %s", where)
                        .isEqualTo(operation.getExtensions().get(who).equals("anyone"));
            } else {
                assertThat(SERVICES).as("x-caller of %s", where).contains((String) operation.getExtensions().get(who));
            }
        }));
        assertThat(ids).hasSize(operations);
    }

    /** "Who owns what" names every path with the service the OpenAPI file gives it, and no path that isn't there. */
    @Test
    void theTableOfOwnersIsTheOpenApiFiles() throws IOException {
        var listed = new TreeMap<String, String>();
        for (var line : section("## Who owns what", "## Who is calling").lines().filter(l -> l.startsWith("| `") && l.contains("/api")).toList()) {
            var cells = line.split("\\|");
            Pattern.compile("`(?:GET )?(/api/[^`]*)`").matcher(cells[1]).results().map(m -> m.group(1))
                    .filter(path -> !path.startsWith("/api/docs"))
                    .forEach(path -> listed.put(path, cells[2].strip().replace("the gateway itself", "gateway")));
        }
        assertThat(listed).isEqualTo(owners("public-api"));
    }

    /** Once the gateway has its routes: each public path is in them, and nothing else is. */
    @Test
    void everyPublicPathIsRouted() throws IOException {
        var file = Path.of("../gateway/src/main/java/com/engineeringwithspringboot/showcase/uber/gateway/Routes.java");
        var routes = Files.exists(file) ? Files.readString(file) : "";
        assumeTrue(routes.contains("\"/api/rides\""), "the gateway has no routes yet");
        var own = Set.of("/api/meta", "/api/system/health");
        assertThat(paths("public-api").keySet()).filteredOn(path -> !own.contains(path))
                .allSatisfy(path -> assertThat(routes).contains("\"" + path + "\""));
        assertThat(Pattern.compile("\"(/(?!v3/api-docs|api/docs/)[^\"]*)\"").matcher(routes).results().map(m -> m.group(1)))
                .isNotEmpty().allSatisfy(route -> assertThat(paths("public-api").keySet()).contains(route));
    }

    @ParameterizedTest
    @CsvSource({"ride-request-event, ride-request", "ride-update-event, ride-update", "driver-event, driver"})
    void eventsFitTheirSchemas(String example, String schema) throws IOException {
        assertThat(errors(event(schema), read("examples/" + example + ".json"))).isEmpty();
    }

    @Test
    void theEventSchemasRefuseWhatTheyShould() throws IOException {
        var declined = read("examples/ride-update-event.json");
        assertThat(errors(event("ride-update"), declined.replace("DECLINED", "NO_DRIVERS"))).as("nobody was found, by an offer").isNotEmpty();
        assertThat(errors(event("ride-update"), declined.replace("\"dee\"", "null"))).as("declined by nobody").isNotEmpty();
        assertThat(errors(event("ride-update"), "{\"type\": \"CANCELLED\", \"rideId\": \"8c1f6f0e-3c0b-4f0e-9a55-0d6c5f1f2a01\", "
                + "\"offerId\": null, \"driverId\": null}")).as("cancelled while nobody was asked").isEmpty();
        assertThat(errors(event("driver"), read("examples/driver-event.json").replace("true", "\"yes\""))).isNotEmpty();
        assertThat(errors(event("ride-request"), read("examples/ride-request-event.json").replace("-26.2041", "-86"))).isNotEmpty();
    }

    @ParameterizedTest
    @CsvSource({"public-api, ride, RidePage", "public-api, driver-now, DriverNow", "public-api, driver-resting, DriverNow", "public-api, ping, Ping",
            "public-api, cancel, Cancel", "public-api, ride-active, Problem", "public-api, ride-changed, Problem", "internal-api, new-offer, NewOffer",
            "internal-api, offer, Offer", "internal-api, nearby, Nearby", "internal-api, push, Push"})
    void examplesFitTheApi(String file, String example, String schema) throws IOException {
        assertThat(errors(api(file, schema), read("examples/" + example + ".json"))).isEmpty();
    }

    @Test
    void theApiRefusesWhatItShould() throws IOException {
        assertThat(errors(api("public-api", "Cancel"), "{}")).as("cancels without saying what").isNotEmpty();
        assertThat(errors(api("public-api", "Cancel"), "{\"while\": \"PICKED_UP\"}")).isNotEmpty();
        assertThat(errors(api("public-api", "Ping"), read("examples/ping.json").replace("{", "{\"driverId\": \"eli\", ")))
                .as("somebody else's position").isNotEmpty();
        assertThat(errors(api("public-api", "Ping"), read("examples/ping.json").replace("14", "0"))).isNotEmpty();
        assertThat(errors(api("internal-api", "Push"), read("examples/push.json").replace("{", "{\"riderName\": \"Ada\", ")))
                .as("a push says nothing about the rider").isNotEmpty();
        assertThat(errors(api("internal-api", "NewOffer"), read("examples/new-offer.json").replace("{\"driverId\"", "{\"windowMillis\": 10000, \"driverId\"")))
                .as("ride-service decides the window").isNotEmpty();
    }

    /** Every code in the OpenAPI files, the vectors, the examples and the services is in the table, with its status and text. */
    @Test
    void everyErrorCodeIsInTheTable() throws IOException {
        var listed = errorTable();
        assertThat(listed).hasSize(33);

        for (var file : List.of("public-api", "internal-api")) {
            Pattern.compile("\\b([45]\\d\\d) (?:\\(|and \\d+ )?`([a-z]+-[a-z-]+|busy)`").matcher(read("openapi/" + file + ".yaml")).results()
                    .forEach(m -> assertThat(listed).as(file).containsEntry(m.group(2), Integer.valueOf(m.group(1))));
        }
        for (var example : List.of("ride-active", "ride-changed")) {
            var problem = JSON.readTree(read("examples/" + example + ".json"));
            assertThat(listed).containsEntry(problem.get("code").asString(), problem.get("status").asInt());
        }
        var rides = JSON.readTree(read("vectors/rides.json"));
        for (var part : Map.of("steps", "answer", "requests", "answer", "answers", "http", "offers", "answer").entrySet()) {
            rides.get(part.getKey()).forEach(c -> {
                if (!c.get("code").isNull()) {
                    assertThat(listed).containsEntry(c.get("code").asString(), c.get(part.getValue()).asInt());
                }
            });
        }

        var readme = read("README.md");
        var constant = Pattern.compile("^\\s+([A-Z_]+)\\(HttpStatus\\.[A-Z_]+,\\s*\"([^\"]+)\"", Pattern.MULTILINE);
        var written = Pattern.compile("Problems\\.write\\([^;\"]*\"([a-z-]+)\"");
        for (var file : sources("src/main/java", ".java")) {
            var source = Files.readString(file);
            written.matcher(source).results().forEach(m -> assertThat(listed).as(file.toString()).containsKey(m.group(1)));
            if (file.getFileName().toString().equals("Refused.java")) {
                constant.matcher(source).results().forEach(m -> {
                    var code = m.group(1).toLowerCase().replace('_', '-');
                    assertThat(listed).as(file.toString()).containsKey(code);
                    assertThat(readme.lines().filter(l -> l.startsWith("| `" + code + "` |")).findFirst().orElseThrow())
                            .as("the text of %s in %s", code, file).contains("| " + m.group(2));
                });
            }
        }
    }

    /** README.md's tokens against each service's {@code callers:}, and against the config of whoever sends them. */
    @Test
    void theTableOfCallerTokensIsWhatTheServicesExpect() throws IOException {
        var listed = new TreeSet<String>();
        Pattern.compile("^\\| `([A-Z_]+_TOKEN)` \\| ([a-z-]+) \\|", Pattern.MULTILINE).matcher(read("README.md")).results()
                .forEach(m -> listed.add(m.group(2) + " " + m.group(1)));
        var expected = new TreeSet<String>();
        for (var service : List.of("ride-service", "location-service", "city")) {
            ((Map<?, ?>) config(service).get("callers")).values()
                    .forEach(token -> expected.add(service + " " + token.toString().replaceAll("[${}]", "")));
        }
        assertThat(listed).hasSize(8).isEqualTo(expected);
        for (var token : listed) {
            var name = token.split(" ")[1];
            var caller = name.substring(0, name.indexOf("_TO_")).toLowerCase();
            assertThat(Files.readString(yaml(caller.equals("gateway") ? caller : caller + "-service"))).contains("token: ${" + name + "}");
        }
    }

    /** Every internal path has a token of its caller's in the table that opens it. */
    @Test
    void everyInternalPathIsOpenedByItsCallersToken() throws IOException {
        var opens = new TreeMap<String, String>();
        Pattern.compile("^\\| `([A-Z]+)_TO_[A-Z]+_TOKEN` \\| ([a-z-]+) \\| (.+) \\|$", Pattern.MULTILINE).matcher(read("README.md")).results()
                .forEach(m -> Pattern.compile("`([^`]+)`").matcher(m.group(3)).results()
                        .forEach(path -> opens.put(m.group(2) + " " + path.group(1), m.group(1).toLowerCase())));
        paths("internal-api").forEach((path, item) -> item.values().forEach(operation -> {
            if (operation instanceof Map<?, ?> op && op.containsKey("x-caller")) {
                var rule = opens.entrySet().stream().filter(e -> (op.get("x-service") + " " + path).startsWith(e.getKey())).toList();
                assertThat(rule).as(path).singleElement().satisfies(e ->
                        assertThat(op.get("x-caller").toString()).startsWith(e.getValue()));
            }
        }));
    }

    /** Every variable a service can't start without is generated by run.sh, and listed in .env.example. */
    @Test
    void everySecretIsGenerated() throws IOException {
        var env = Files.readString(Path.of("../.env.example"));
        var run = Files.readString(Path.of("../run.sh"));
        var generated = Set.of(run.substring(run.indexOf("SECRET_VARS=\"") + 13, run.indexOf("\"\nURLS=")).trim().split("\\s+"));
        var needed = new TreeSet<String>();
        for (var service : SERVICES) {
            needed.addAll(withoutDefault(service));
        }
        Pattern.compile("\\$\\{([A-Z_]+):\\?").matcher(Files.readString(Path.of("../compose.yaml"))).results()
                .forEach(m -> needed.add(m.group(1)));
        assertThat(generated).isEqualTo(needed);
        assertThat(generated).allSatisfy(name -> assertThat(env).contains("\n" + name + "=change-me\n"));
    }

    /** compose.yaml hands each service every variable it can't start without, limits every container and keeps ports local. */
    @Test
    void composeGivesEachServiceWhatItNeeds() throws IOException {
        Map<String, Object> compose = new Yaml().load(Files.readString(Path.of("../compose.yaml")));
        @SuppressWarnings("unchecked")
        var services = (Map<String, Map<String, Object>>) compose.get("services");
        for (var service : SERVICES) {
            var environment = (Map<?, ?>) services.get(service).get("environment");
            assertThat(withoutDefault(service)).as(service).isNotEmpty()
                    .allSatisfy(name -> assertThat((Object) environment.get(name)).isEqualTo("${" + name + ":?}"));
        }
        services.forEach((name, service) -> {
            assertThat(service).as(name).containsKeys("mem_limit", "cpus", "logging");
            if (service.get("ports") instanceof List<?> ports) {
                assertThat(ports).as(name).allSatisfy(port -> assertThat(port.toString()).startsWith("127.0.0.1:311"));
            }
        });
        assertThat(services.get("city").get("networks")).as("outsiders reach the gateway only").isEqualTo(List.of("outside"));
    }

    /** Ports by service, 31100 to 31104 and 31150 to 31154, where compose.yaml and the gateway look for them. */
    @Test
    void portsAreThePlans() throws IOException {
        var gateway = Files.readString(yaml("gateway"));
        var compose = Files.readString(Path.of("../compose.yaml"));
        for (int i = 0; i < SERVICES.size(); i++) {
            var config = Files.readString(yaml(SERVICES.get(i)));
            assertThat(config).contains("port: ${PORT:" + (31100 + i) + "}", "port: ${MANAGEMENT_PORT:" + (31150 + i) + "}");
            if (i > 0) {
                assertThat(gateway).contains("http://localhost:" + (31150 + i) + "}");
                assertThat(compose).contains("http://" + SERVICES.get(i) + ":" + (31150 + i));
                if (!SERVICES.get(i).equals("matching-service")) {                     // nobody calls it
                    assertThat(gateway).contains("http://localhost:" + (31100 + i) + "}");
                    assertThat(compose).contains("http://" + SERVICES.get(i) + ":" + (31100 + i) + "\n");
                }
            }
        }
        assertThat(gateway).doesNotContain("localhost:31103");
    }

    /** The topics of events.md are those the services' config names. */
    @Test
    void topicsAreNamedAlike() throws IOException {
        assertThat(topics("ride")).containsEntry("requests", "uber.ride-requests").containsEntry("updates", "uber.ride-updates")
                .containsEntry("drivers", "uber.drivers").containsEntry("partitions", 4);
        assertThat(topics("matching")).containsEntry("requests", "uber.ride-requests").containsEntry("updates", "uber.ride-updates")
                .containsEntry("partitions", 4);
        assertThat(topics("location")).containsEntry("drivers", "uber.drivers").containsEntry("partitions", 4);
        assertThat(read("events.md")).contains("| | `uber.ride-requests` | `uber.ride-updates` | `uber.drivers` |", "| Partitions | 4 | 4 | 4 |");
    }

    /** Gap 15: a dead instance's partitions come back within 10 s. */
    @Test
    void consumersAreMissedAfterTenSeconds() throws IOException {
        for (var service : List.of("matching-service", "location-service")) {
            assertThat(Files.readString(yaml(service))).as(service).contains("session.timeout.ms: 10000", "heartbeat.interval.ms: 3000");
        }
        assertThat(read("events.md")).contains("`session.timeout.ms` 10,000", "`heartbeat.interval.ms` 3,000");
    }

    /** Every gap of PLAN.md has its row, and what the row points to is there. */
    @Test
    void everyGapHasItsPlace() throws IOException {
        var plan = Files.readString(Path.of("../PLAN.md"));
        var gaps = plan.substring(plan.indexOf("### Gaps to close"), plan.indexOf("## Shape"));
        long planned = Pattern.compile("^\\d+\\. \\*\\*", Pattern.MULTILINE).matcher(gaps).results().count();
        var rows = Pattern.compile("^\\| (\\d+) \\| [^|]+ \\| (.+) \\|$", Pattern.MULTILINE)
                .matcher(section("## Where each gap is closed", "## Names QA relies on")).results().toList();
        assertThat(rows).hasSize(15).hasSize((int) planned);
        for (int i = 0; i < rows.size(); i++) {
            assertThat(rows.get(i).group(1)).isEqualTo(String.valueOf(i + 1));
            for (var place : Pattern.compile("`([a-z]+\\.md)`, \"([^\"]+)\"").matcher(rows.get(i).group(2)).results().toList()) {
                assertThat(read(place.group(1))).as("gap %d", i + 1).contains("\n## " + place.group(2) + "\n");
            }
        }
    }

    private static Map<String, Integer> errorTable() throws IOException {
        var listed = new TreeMap<String, Integer>();
        Pattern.compile("^\\| `([a-z-]+)` \\| ([45]\\d\\d) \\| ([^|]+) \\| [A-Z][^|]+\\|", Pattern.MULTILINE).matcher(read("README.md")).results()
                .forEach(m -> {
                    assertThat(listed.put(m.group(1), Integer.valueOf(m.group(2)))).as("%s is listed once", m.group(1)).isNull();
                    assertThat(m.group(3).split(", ")).as(m.group(1)).allSatisfy(from ->
                            assertThat(from.equals("any") || from.equals("services") || SERVICES.contains(from)).as(from).isTrue());
                });
        return listed;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> paths(String file) throws IOException {
        Map<String, Object> api = new Yaml().load(read("openapi/" + file + ".yaml"));
        return (Map<String, Map<String, Object>>) api.get("paths");
    }

    private static Map<String, String> owners(String file) throws IOException {
        var owners = new TreeMap<String, String>();
        paths(file).forEach((path, item) -> item.values().forEach(operation -> {
            if (operation instanceof Map<?, ?> op && op.containsKey("x-service")) {
                owners.put(path, op.get("x-service").toString());
            }
        }));
        return owners;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> topics(String service) throws IOException {
        return (Map<String, Object>) ((Map<String, Object>) config(service + "-service").get(service)).get("topics");
    }

    private static Map<String, Object> config(String service) throws IOException {
        return new Yaml().load(Files.readString(yaml(service)));
    }

    private static Path yaml(String service) {
        return Path.of("..", service, "src/main/resources", service + ".yaml");
    }

    private static Set<String> withoutDefault(String service) throws IOException {
        var names = new TreeSet<String>();
        Pattern.compile("\\$\\{([A-Z_]+)}").matcher(Files.readString(yaml(service))).results().forEach(m -> names.add(m.group(1)));
        return names;
    }

    private static List<Path> sources(String folder, String suffix) throws IOException {
        var found = new ArrayList<Path>();
        for (var service : SERVICES) {
            try (Stream<Path> files = Files.walk(Path.of("..", service, folder))) {
                files.filter(f -> f.toString().endsWith(suffix)).forEach(found::add);
            }
        }
        return found;
    }

    private static String section(String from, String to) throws IOException {
        var readme = read("README.md");
        return readme.substring(readme.indexOf(from), readme.indexOf(to));
    }

    private static String event(String name) throws IOException {
        return read("events/" + name + ".schema.json");
    }

    /** One of the OpenAPI file's schemas as a JSON schema of its own: OpenAPI 3.1's are JSON Schema 2020-12. */
    private static String api(String file, String name) throws IOException {
        JsonNode api = JSON.valueToTree(new Yaml().load(read("openapi/" + file + ".yaml")));
        var schema = JSON.createObjectNode().put("$ref", "#/components/schemas/" + name);
        schema.set("components", api.get("components"));
        return schema.toString();
    }

    private static List<String> errors(String schema, String json) {
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schema, InputFormat.JSON)
                .validate(json, InputFormat.JSON).stream().map(Object::toString).toList();
    }

    static String read(String file) throws IOException {
        return Files.readString(CONTRACTS.resolve(file));
    }
}
