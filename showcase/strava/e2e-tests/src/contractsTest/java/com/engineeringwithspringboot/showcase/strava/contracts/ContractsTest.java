package com.engineeringwithspringboot.showcase.strava.contracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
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
            List.of("gateway", "activity-service", "live-service", "leaderboard-service", "companions");

    @Test
    void openApiParsesAndEveryOperationHasAnOwner() {
        var options = new ParseOptions();
        options.setResolve(true);
        var result = new OpenAPIV3Parser()
                .readLocation(CONTRACTS.resolve("openapi/public-api.yaml").toAbsolutePath().toString(), null, options);

        assertThat(result.getMessages()).isNullOrEmpty();
        var ids = new TreeSet<String>();
        result.getOpenAPI().getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            var where = method + " " + path;
            assertThat(operation.getOperationId()).as("operationId of %s", where).isNotBlank();
            assertThat(ids.add(operation.getOperationId())).as("operationId of %s is its own", where).isTrue();
            assertThat(operation.getExtensions()).as(where).containsKeys("x-service", "x-role");
            assertThat(SERVICES).as(where).contains((String) operation.getExtensions().get("x-service"));
            assertThat(operation.getExtensions().get("x-role")).as("x-role of %s", where).isIn("athlete", "anyone");
        }));
        assertThat(ids).hasSize(22);
    }

    /** "Who owns what" names every path with the service the OpenAPI file gives it, and no path that isn't there. */
    @Test
    void theTableOfOwnersIsTheOpenApiFiles() throws IOException {
        var table = section("## Who owns what", "## Who is calling");
        var listed = new TreeMap<String, String>();
        for (var line : table.lines().filter(l -> l.startsWith("| ") && l.contains("`/api") || l.startsWith("| `GET /api")).toList()) {
            var cells = line.split("\\|");
            Pattern.compile("`(?:GET )?(/api/[^`]*)`").matcher(cells[1]).results().map(m -> m.group(1))
                    .filter(path -> !path.startsWith("/api/docs"))
                    .forEach(path -> listed.put(path, cells[2].strip().replace("the gateway itself", "gateway")));
        }
        var expected = new TreeMap<String, String>();
        paths().forEach((path, item) -> item.forEach((method, operation) -> {
            if (operation instanceof Map<?, ?> op && op.containsKey("x-service")) {
                expected.put(path, op.get("x-service").toString());
            }
        }));
        assertThat(listed).isEqualTo(expected);
    }

    /** Once the gateway has its routes: each public path is in them, and nothing else is. */
    @Test
    void everyPublicPathIsRouted() throws IOException {
        var file = Path.of("../gateway/src/main/java/com/engineeringwithspringboot/showcase/strava/gateway/Routes.java");
        assumeTrue(Files.exists(file), "the gateway has no Routes yet");
        var routes = Files.readString(file);
        var own = Set.of("/api/meta", "/api/system/health");
        assertThat(paths().keySet()).filteredOn(path -> !own.contains(path))
                .allSatisfy(path -> assertThat(routes).contains("\"" + path + "\""));
        assertThat(Pattern.compile("\"(/(?!v3/api-docs|api/docs/)[^\"]*)\"").matcher(routes).results().map(m -> m.group(1)))
                .isNotEmpty().allSatisfy(route -> assertThat(paths().keySet()).contains(route));
    }

    @ParameterizedTest
    @CsvSource({"activity-event, activity", "friendship-event, friendship"})
    void eventsFitTheirSchemas(String example, String schema) throws IOException {
        assertThat(errors(event(schema), read("examples/" + example + ".json"))).isEmpty();
    }

    @Test
    void theEventSchemasRefuseWhatTheyShould() throws IOException {
        var friendship = read("examples/friendship-event.json");
        assertThat(errors(event("friendship"), friendship.replace(", \"version\": 1", ""))).as("no version").isNotEmpty();
        assertThat(errors(event("friendship"), friendship.replace("\"ben\"", "\"a|b\""))).as("a key in an id").isNotEmpty();
        var activity = read("examples/activity-event.json");
        assertThat(errors(event("activity"), activity.replace("COMPLETE", "RECORDING"))).isNotEmpty();
        assertThat(errors(event("activity"), activity.replace("479", "-1"))).isNotEmpty();
    }

    @ParameterizedTest
    @CsvSource({"points, Points", "complete, Complete", "live-update, LiveUpdate", "live-view, LiveView", "points-missing, Problem"})
    void examplesFitTheApi(String example, String schema) throws IOException {
        assertThat(errors(api(schema), read("examples/" + example + ".json"))).isEmpty();
    }

    @Test
    void theFileOfARefusedRecordingIsMadeOfTheApisParts() throws IOException {
        var file = JSON.readTree(read("examples/recording-file.json"));
        assertThat(errors(api("Points"), file.get("points").toString())).isEmpty();
        assertThat(file.propertyNames()).containsExactlyInAnyOrder("activityId", "athleteId", "type", "states", "points", "refusal");
    }

    @Test
    void theApiRefusesWhatItShould() throws IOException {
        var complete = read("examples/complete.json");
        assertThat(errors(api("Complete"), complete.replace("\"RIDE\"", "\"SWIM\""))).isNotEmpty();
        assertThat(errors(api("Complete"), complete.replace("{\"type\"", "{\"athleteId\": \"ada\", \"type\"").replace("{\n  \"type\"",
                "{\n  \"athleteId\": \"ada\", \"type\""))).as("a field it doesn't know").isNotEmpty();
        assertThat(errors(api("Points"), "{\"lat\": [90.5], \"lon\": [0], \"at\": [0]}")).isNotEmpty();
    }

    /** Every code in the OpenAPI file and in the services is in the table, with its status; the gateway's and everybody's too. */
    @Test
    void everyErrorCodeIsInTheTable() throws IOException {
        var listed = errorTable();
        assertThat(listed).hasSize(25);

        Pattern.compile("\\b([45]\\d\\d) (?:and \\d+ )?`([a-z-]+)`").matcher(read("openapi/public-api.yaml")).results()
                .forEach(m -> assertThat(listed).as("the OpenAPI file").containsEntry(m.group(2), Integer.valueOf(m.group(1))));
        var problem = JSON.readTree(read("examples/points-missing.json"));
        assertThat(listed).containsEntry(problem.get("code").asString(), problem.get("status").asInt());
        JSON.readTree(read("vectors/saving.json")).get("answers").get("cases").forEach(c -> {
            if (!c.get("code").isNull()) {
                assertThat(listed).containsEntry(c.get("code").asString(), c.get("status").asInt());
            }
        });

        var constant = Pattern.compile("^\\s+([A-Z_]+)\\(HttpStatus\\.([A-Z_]+)", Pattern.MULTILINE);
        var written = Pattern.compile("Problems\\.write\\([^;\"]*\"([a-z-]+)\"");
        for (var file : sources("src/main/java", ".java")) {
            var source = Files.readString(file);
            written.matcher(source).results().forEach(m -> assertThat(listed).as(file.toString()).containsKey(m.group(1)));
            if (file.getFileName().toString().equals("Refused.java")) {
                constant.matcher(source).results().forEach(m -> assertThat(listed).as(file.toString())
                        .containsKey(m.group(1).toLowerCase().replace('_', '-')));
            }
        }
    }

    /** README.md's tokens against each service's {@code callers:}, and the gateway's against all of them. */
    @Test
    void theTableOfCallerTokensIsWhatTheServicesExpect() throws IOException {
        var listed = new TreeSet<String>();
        Pattern.compile("^\\| `([A-Z_]+_TOKEN)` \\| ([a-z-]+) \\|", Pattern.MULTILINE).matcher(read("README.md")).results()
                .forEach(m -> listed.add(m.group(2) + " " + m.group(1)));
        var expected = new TreeSet<String>();
        for (var service : SERVICES.subList(1, SERVICES.size())) {
            var callers = config(service).get("callers");
            ((Map<?, ?>) callers).values().forEach(token -> expected.add(service + " " + token.toString().replaceAll("[${}]", "")));
        }
        assertThat(listed).hasSize(4).isEqualTo(expected);
        var gateway = Files.readString(yaml("gateway"));
        assertThat(listed).allSatisfy(token -> assertThat(gateway).contains("token: ${" + token.split(" ")[1] + "}"));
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
        assertThat(services.get("companions").get("networks")).as("outsiders reach the gateway only").isEqualTo(List.of("outside"));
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
                assertThat(gateway).contains("http://localhost:" + (31100 + i) + "}", "http://localhost:" + (31150 + i) + "}");
                assertThat(compose).contains("http://" + SERVICES.get(i) + ":" + (31100 + i) + "\n", "http://" + SERVICES.get(i) + ":" + (31150 + i));
            }
        }
    }

    /** The topics of events.md are those the services' config names. */
    @Test
    void topicsAreNamedAlike() throws IOException {
        assertThat(topics("activity")).containsEntry("activities", "fellmark.activities").containsEntry("friendships", "fellmark.friendships")
                .containsEntry("partitions", 4);
        assertThat(topics("live")).containsEntry("friendships", "fellmark.friendships");
        assertThat(topics("leaderboard")).containsEntry("activities", "fellmark.activities").containsEntry("partitions", 4);
        assertThat(read("events.md")).contains("`fellmark.activities`", "`fellmark.friendships`", "| Partitions | 4 | 1 |");
    }

    /** The shards in README.md's table of people, by its own rule. */
    @Test
    void thePeoplesShardsAreRight() throws Exception {
        var row = Pattern.compile("^\\| `([a-z]+)` \\| [A-Z][a-z]+ \\| [A-Z]{2} \\| (?:RUN|RIDE) \\| ([0-3]) \\|", Pattern.MULTILINE);
        var people = row.matcher(read("README.md")).results().toList();
        assertThat(people).hasSize(8);
        for (var person : people) {
            var digest = MessageDigest.getInstance("MD5").digest(person.group(1).getBytes(StandardCharsets.UTF_8));
            assertThat(Long.remainderUnsigned(ByteBuffer.wrap(digest).getLong(), 4)).as(person.group(1))
                    .isEqualTo(Long.parseLong(person.group(2)));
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
    private static Map<String, Map<String, Object>> paths() throws IOException {
        Map<String, Object> api = new Yaml().load(read("openapi/public-api.yaml"));
        return (Map<String, Map<String, Object>>) api.get("paths");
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
    private static String api(String name) throws IOException {
        JsonNode api = JSON.valueToTree(new Yaml().load(read("openapi/public-api.yaml")));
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
