package com.engineeringwithspringboot.showcase.youtube.contracts;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The contracts as files: they parse, their examples fit their schemas, the vectors hold with Java (they were made with
 * Python), and the tables in README.md list exactly the routes, error codes and tokens the services have.
 */
class ContractsTest {

    private static final Path CONTRACTS = Path.of("../contracts");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> SERVICES = Set.of("gateway", "video-service", "processing-service");

    @ParameterizedTest
    @ValueSource(strings = {"public-api", "internal-api"})
    void openApiParsesAndEveryOperationHasAnOwner(String name) {
        var options = new ParseOptions();
        options.setResolve(true);
        var result = new OpenAPIV3Parser()
                .readLocation(CONTRACTS.resolve("openapi/" + name + ".yaml").toAbsolutePath().toString(), null, options);

        assertThat(result.getMessages()).isNullOrEmpty();
        assertThat(result.getOpenAPI().getPaths()).isNotEmpty();
        var ids = new TreeSet<String>();
        result.getOpenAPI().getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            var where = method + " " + path;
            assertThat(operation.getOperationId()).as("operationId of %s", where).isNotBlank();
            assertThat(ids.add(operation.getOperationId())).as("operationId of %s is its own", where).isTrue();
            assertThat(operation.getExtensions()).as(where).containsKey("x-service");
            assertThat(SERVICES).as(where).contains((String) operation.getExtensions().get("x-service"));
            if (name.equals("public-api")) {
                assertThat(operation.getExtensions().get("x-role")).as("x-role of %s", where)
                        .isIn("person", "maker", "anyone");
            } else {
                assertThat(operation.getExtensions().get("x-caller")).as("x-caller of %s", where)
                        .isIn("processing-service", "storage");
            }
        }));
    }

    /** Every public path is in "Who owns what" and, unless it is the gateway's own, in the gateway's routes; and no other is. */
    @Test
    void everyPublicPathIsInTheTableOfOwnersAndRouted() throws IOException {
        var readme = read("README.md");
        var table = readme.substring(readme.indexOf("## Who owns what"), readme.indexOf("## Who is calling"));
        var routes = Files.readString(Path.of("../gateway/src/main/java/com/engineeringwithspringboot/showcase/youtube/"
                + "gateway/Routes.java"));
        var paths = Pattern.compile("^  (/\\S+):$", Pattern.MULTILINE).matcher(read("openapi/public-api.yaml"));
        var found = new TreeSet<String>();
        while (paths.find()) {
            var path = paths.group(1);
            assertThat(table).as(path).containsPattern("[` ]" + Pattern.quote(path) + "`");
            if (!Set.of("/api/meta", "/api/system/health").contains(path)) {
                assertThat(routes).as("the gateway's routes").contains("\"" + path + "\"");
            }
            found.add(path);
        }
        assertThat(found).hasSizeGreaterThan(10);
        assertThat(Pattern.compile("\"(/(?!v3/api-docs|api/docs/)[^\"]*)\"").matcher(routes).results().map(m -> m.group(1)))
                .as("what the gateway routes").isNotEmpty().allSatisfy(route -> assertThat(found).contains(route));
    }

    @ParameterizedTest
    @CsvSource({"storage-event", "published"})
    void examplesFitTheirSchemas(String name) throws IOException {
        assertThat(errors(name, read("examples/" + name + ".json"))).isEmpty();
    }

    @Test
    void theSchemasRefuseWhatTheyShould() throws IOException {
        var published = read("examples/published.json");
        for (var path : List.of("../x.m3u8", "/master.m3u8", "a//b", "a/../b", "a%2fb", "a/", ".hidden", "")) {
            assertThat(errors("published", published.replace("\"master.m3u8\"", "\"" + path + "\""))).as(path).isNotEmpty();
        }
        assertThat(errors("published", published.replace("\"720p\"", "\"1080p\""))).isNotEmpty();
        var event = read("examples/storage-event.json");
        assertThat(errors("storage-event", event.replace("uploads%2F", "media%2F"))).isNotEmpty();
    }

    /** edge.md's rule, written out once more; nginx decides the same way (qa/exploratory/storage.mjs). */
    @Test
    void watchingVectorsHold() throws Exception {
        var vectors = JSON.readTree(read("vectors/watching.json"));
        var secret = text(vectors, "secret");
        var address = Pattern.compile("/v/([A-Za-z0-9_-]{22})/([0-9]{1,12})/([0-9a-f-]{36})/([A-Za-z0-9_-]+(?:[./][A-Za-z0-9_-]+)*)");
        for (var v : vectors.get("cases")) {
            var parts = address.matcher(text(v, "path"));
            int status;
            if (!parts.matches()) {
                status = 404;
            } else {
                var digest = MessageDigest.getInstance("MD5")
                        .digest((parts.group(2) + "/" + parts.group(3) + " " + secret).getBytes(UTF_8));
                var token = Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
                status = !token.equals(parts.group(1)) ? 403
                        : Long.parseLong(parts.group(2)) < Instant.now().getEpochSecond() ? 410 : 200;
            }
            assertThat(status).as(text(v, "name")).isEqualTo(v.get("status").asInt());
        }
    }

    @Test
    void fingerprintVectorsHold() throws Exception {
        int mib = 1 << 20;
        for (var v : JSON.readTree(read("vectors/fingerprint.json")).get("cases")) {
            int size = v.get("sizeBytes").asInt();
            var file = new byte[size];
            for (int i = 0; i < size; i++) {
                file[i] = (byte) ((i * 31L + i / 65536) % 251);
            }
            var input = new ByteArrayOutputStream();
            input.writeBytes((size + "\n").getBytes(UTF_8));
            input.writeBytes(Arrays.copyOfRange(file, 0, Math.min(size, mib)));
            input.writeBytes(Arrays.copyOfRange(file, Math.max(0, size - mib), size));
            var hash = MessageDigest.getInstance("SHA-256").digest(input.toByteArray());
            assertThat(HexFormat.of().formatHex(hash)).as("%s bytes", size).isEqualTo(text(v, "fingerprint"));
        }
    }

    /** positions.md's table, written out once more. */
    @Test
    void positionVectorsHold() throws IOException {
        var vectors = JSON.readTree(read("vectors/positions.json"));
        double length = vectors.get("lengthSeconds").asDouble();
        for (var v : vectors.get("cases")) {
            var stored = v.get("stored").isNull() ? new double[] {0, 0, 0}
                    : new double[] {v.get("stored").get(0).asDouble(), v.get("stored").get(1).asDouble(),
                            v.get("stored").get(2).asDouble()};
            for (var report : v.get("reports")) {
                double viewing = report.get("viewing").asDouble();
                double order = report.get("order").asDouble();
                String result;
                if (viewing > stored[0] || viewing == stored[0] && order > stored[1]) {
                    stored = new double[] {viewing, order, Math.min(length, report.get("position").asDouble())};
                    result = "saved";
                } else {
                    result = viewing == stored[0] ? "late" : "superseded";
                }
                assertThat(result).as("%s: %s", text(v, "name"), report).isEqualTo(text(report, "result"));
                assertThat(stored[2]).as("%s: %s", text(v, "name"), report)
                        .isEqualTo(report.get("positionAfter").asDouble());
            }
        }
        for (var v : vectors.get("startAt")) {
            double position = v.get("stored").isNull() ? 0 : v.get("stored").asDouble();
            assertThat(position >= 3 && position <= length - 5 ? position : 0).isEqualTo(v.get("startAt").asDouble());
        }
    }

    /** README.md's table against the code: every {@code Refused.Code}, and every code a filter or handler writes itself. */
    @Test
    void theErrorTableListsExactlyTheCodesInTheCode() throws IOException {
        var listed = new TreeSet<String>();
        var row = Pattern.compile("^\\| `([a-z-]+)` \\| [45]\\d\\d \\|", Pattern.MULTILINE).matcher(read("README.md"));
        while (row.find()) {
            assertThat(listed.add(row.group(1))).as("%s is listed once", row.group(1)).isTrue();
        }

        var constant = Pattern.compile("^\\s+([A-Z_]+)\\(HttpStatus\\.", Pattern.MULTILINE);
        var written = Pattern.compile("Problems\\.write\\([^;\"]*\"([a-z-]+)\"");
        var literal = Pattern.compile("\"((?:[a-z]+-)+[a-z]+|busy|unexpected)\"");
        var inFilter = Pattern.compile("\\\\\"code\\\\\":\\\\\"([a-z-]+)");
        var inSwitch = Pattern.compile("(?:->|\\?|:) \"([a-z]+(?:-[a-z]+)*)\"");
        var inCode = new TreeSet<String>();
        for (var file : sources("src/main/java", ".java")) {
            var source = Files.readString(file);
            written.matcher(source).results().forEach(m -> inCode.add(m.group(1)));
            switch (file.getFileName().toString()) {
                case "Refused.java" -> constant.matcher(source).results()
                        .forEach(m -> inCode.add(m.group(1).toLowerCase().replace('_', '-')));
                case "ApiErrors.java", "CallerTokens.java", "UpstreamErrors.java" ->
                        literal.matcher(source).results().forEach(m -> inCode.add(m.group(1)));
                case "BodyLimit.java", "PlainPaths.java", "RequestLimit.java" ->
                        inFilter.matcher(source).results().forEach(m -> inCode.add(m.group(1)));
                case "ProblemReportValve.java" ->
                        inSwitch.matcher(source).results().forEach(m -> inCode.add(m.group(1)));
                default -> { }
            }
        }
        assertThat(listed).isEqualTo(inCode);
    }

    /** The status in README.md's table against each {@code Refused.Code}'s. */
    @Test
    void theErrorTableHasTheStatusesOfTheCode() throws IOException {
        var readme = read("README.md");
        var constant = Pattern.compile("^\\s+([A-Z_]+)\\(HttpStatus\\.([A-Z_]+)", Pattern.MULTILINE);
        var statuses = Map.of("BAD_REQUEST", 400, "UNAUTHORIZED", 401, "FORBIDDEN", 403, "NOT_FOUND", 404, "CONFLICT", 409,
                "BAD_GATEWAY", 502, "SERVICE_UNAVAILABLE", 503, "GATEWAY_TIMEOUT", 504);
        int checked = 0;
        for (var file : sources("src/main/java", "Refused.java")) {
            for (var code : constant.matcher(Files.readString(file)).results().toList()) {
                var key = code.group(1).toLowerCase().replace('_', '-');
                assertThat(readme).as(file.toString()).contains("| `" + key + "` | " + statuses.get(code.group(2)) + " |");
                checked++;
            }
        }
        assertThat(checked).isGreaterThan(5);
    }

    /** README.md's tokens against each service's {@code callers:}, and .env.example, which run.sh fills in. */
    @Test
    void theTableOfCallerTokensIsWhatTheServicesExpect() throws IOException {
        var listed = new TreeSet<String>();
        Pattern.compile("^\\| `([A-Z_]+_TOKEN)` \\| ([a-z-]+) \\|", Pattern.MULTILINE).matcher(read("README.md")).results()
                .forEach(m -> listed.add(m.group(2) + " " + m.group(1)));

        var expected = new TreeSet<String>();
        for (var file : sources("src/main/resources", ".yaml")) {
            var yaml = Files.readString(file);
            if (yaml.contains("\ncallers:")) {
                var callers = yaml.substring(yaml.indexOf("\ncallers:"), yaml.indexOf("\napi:"));
                Pattern.compile("\\$\\{([A-Z_]+_TOKEN)}").matcher(callers).results().forEach(m -> expected.add(
                        file.getFileName().toString().replace(".yaml", "") + " " + m.group(1)));
            }
        }
        assertThat(listed).hasSize(4).isEqualTo(expected);
    }

    /** Every variable a service can't start without is generated by run.sh. */
    @Test
    void everySecretIsGenerated() throws IOException {
        var env = Files.readString(Path.of("../.env.example"));
        var run = Files.readString(Path.of("../run.sh"));
        var generated = Set.of(run.substring(run.indexOf("SECRET_VARS=\"") + 13, run.indexOf("\"\nURLS=")).trim().split("\\s+"));
        var needed = new TreeSet<String>();
        for (var file : sources("src/main/resources", ".yaml")) {
            Pattern.compile("\\$\\{([A-Z_]+)}").matcher(Files.readString(file)).results().forEach(m -> needed.add(m.group(1)));
        }
        assertThat(needed).isNotEmpty();
        assertThat(generated).containsAll(needed);
        assertThat(generated).allSatisfy(name -> assertThat(env).contains("\n" + name + "=change-me\n"));
    }

    /** compose.yaml hands each service every variable it can't start without: both ends of each caller token among them. */
    @Test
    void composeGivesEachServiceWhatItNeeds() throws IOException {
        var compose = Files.readString(Path.of("../compose.yaml"));
        for (var service : SERVICES) {
            int start = compose.indexOf("\n  " + service + ":\n");
            var block = compose.substring(start, compose.indexOf("\n    networks:", start));
            var needed = Pattern.compile("\\$\\{([A-Z_]+)}").matcher(Files.readString(
                    Path.of("..", service, "src/main/resources", service + ".yaml"))).results().map(m -> m.group(1)).toList();
            assertThat(needed).as(service).hasSizeGreaterThan(1)
                    .allSatisfy(name -> assertThat(block).contains("      " + name + ": ${" + name + ":?}\n"));
        }
        var storage = compose.substring(compose.indexOf("\n  rustfs:\n"), compose.indexOf("\n  storage-setup:\n"));
        assertThat(storage).as("the fourth caller").contains("_AUTH_TOKEN_PROCESSING: ${STORAGE_EVENTS_TOKEN:?}\n");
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

    private static List<String> errors(String schema, String json) throws IOException {
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(read("schemas/" + schema + ".schema.json"), InputFormat.JSON)
                .validate(json, InputFormat.JSON).stream().map(Object::toString).toList();
    }

    private static String read(String file) throws IOException {
        return Files.readString(CONTRACTS.resolve(file));
    }

    private static String text(JsonNode node, String field) {
        return node.required(field).asString();
    }
}
