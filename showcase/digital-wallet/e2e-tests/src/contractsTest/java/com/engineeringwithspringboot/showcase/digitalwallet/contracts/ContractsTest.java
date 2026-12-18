package com.engineeringwithspringboot.showcase.digitalwallet.contracts;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The contracts as files: they parse, their examples fit their schemas, the signature vectors hold with Java's crypto
 * (they were made with Node's), and the tables in README.md list exactly the error codes and tokens the services have.
 */
class ContractsTest {

    private static final Path CONTRACTS = Path.of("../contracts");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> SERVICES = Set.of("gateway", "wallet-service", "funding-service",
            "notification-service", "outside-world");

    @ParameterizedTest
    @ValueSource(strings = {"public-api", "postings-api", "network-api", "demo-api"})
    void openApiParsesAndEveryOperationHasAnOwner(String name) {
        var options = new ParseOptions();
        options.setResolve(true);
        var result = new OpenAPIV3Parser()
                .readLocation(CONTRACTS.resolve("openapi/" + name + ".yaml").toAbsolutePath().toString(), null, options);

        assertThat(result.getMessages()).isNullOrEmpty();
        assertThat(result.getOpenAPI().getPaths()).isNotEmpty();
        var ids = new TreeSet<String>();
        var atTheGateway = Set.of("public-api", "demo-api").contains(name);
        result.getOpenAPI().getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            var where = method + " " + path;
            assertThat(operation.getOperationId()).as("operationId of %s", where).isNotBlank();
            assertThat(ids.add(operation.getOperationId())).as("operationId of %s is its own", where).isTrue();
            assertThat(operation.getExtensions()).as(where).containsKey("x-service");
            assertThat(SERVICES).as(where).contains((String) operation.getExtensions().get("x-service"));
            if (atTheGateway) {
                assertThat(operation.getExtensions().get("x-role")).as("x-role of %s", where)
                        .isIn("person", "operator", "anyone");
            }
        }));
    }

    /** Every path has its row in "Who owns what", so that the gateway's routes can be written from either. */
    @ParameterizedTest
    @ValueSource(strings = {"public-api", "demo-api"})
    void everyPathAtTheGatewayIsInTheTableOfOwners(String name) throws IOException {
        var readme = read("README.md");
        var table = readme.substring(readme.indexOf("## Who owns what"), readme.indexOf("## Who is calling"));
        var paths = Pattern.compile("^  (/\\S+):$", Pattern.MULTILINE).matcher(read("openapi/" + name + ".yaml"));
        while (paths.find()) {
            var path = paths.group(1).startsWith("/api/demo/") ? "/api/demo/**" : paths.group(1);
            assertThat(table).as(path).containsPattern("[` ]" + Pattern.quote(path) + "`");
        }
    }

    @ParameterizedTest
    @CsvSource({"wallet-movement, movement-transfer", "wallet-movement, movement-cash-out-paid",
            "network-event, network-payout-paid"})
    void examplesFitTheirSchemas(String schema, String example) throws IOException {
        assertThat(errors(schema, read("events/examples/" + example + ".json"))).isEmpty();
    }

    @Test
    void theSchemasRefuseWhatTheyShould() throws IOException {
        var transfer = read("events/examples/movement-transfer.json");
        assertThat(errors("wallet-movement", transfer.replace("\"transfer\"", "\"gift\""))).isNotEmpty();
        assertThat(errors("wallet-movement", transfer.replace("\"amount\": 3000", "\"amount\": \"3000\""))).isNotEmpty();
        assertThat(errors("wallet-movement", transfer.replace("\"transfer\"", "\"top_up\""))).isNotEmpty();
        var event = read("events/examples/network-payout-paid.json");
        assertThat(errors("network-event", event.replace("evt_", "event-"))).isNotEmpty();
    }

    @Test
    void networkSignatureVectorsHold() throws Exception {
        var vectors = JSON.readTree(read("vectors/network-signature.json"));
        assertThat(errors("network-event", text(vectors, "body"))).isEmpty();
        assertThat(vectors.get("timestamp").asLong() + "." + text(vectors, "body")).isEqualTo(text(vectors, "signedText"));
        for (var v : vectors.get("cases")) {
            assertThat(valid(text(v, "header"), text(vectors, "body"), text(vectors, "secret"), v.get("now").asLong()))
                    .as(text(v, "name")).isEqualTo(v.get("valid").asBoolean());
        }
    }

    /** events.md's rules, written out once more. */
    private static boolean valid(String header, String body, String secret, long now) throws Exception {
        String t = null;
        var signatures = new TreeSet<String>();
        for (var part : header.split(",")) {
            var pair = part.split("=", 2);
            if (pair[0].equals("t")) {
                t = pair[1];
            } else if (pair[0].equals("v1")) {
                signatures.add(pair[1]);
            }
        }
        if (t == null || Math.abs(now - Long.parseLong(t)) > 300) {
            return false;
        }
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"));
        var expected = HexFormat.of().formatHex(mac.doFinal((t + "." + body).getBytes(UTF_8))).getBytes(UTF_8);
        return signatures.stream().anyMatch(s -> MessageDigest.isEqual(expected, s.getBytes(UTF_8)));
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
        var literal = Pattern.compile("\"((?:[a-z]+-)+[a-z]+|busy|unexpected)\"");
        var inFilter = Pattern.compile("\\\\\"code\\\\\":\\\\\"([a-z-]+)");
        var inSwitch = Pattern.compile("(?:->|\\?|:) \"([a-z]+(?:-[a-z]+)*)\"");
        var inCode = new TreeSet<String>();
        for (var file : sources("src/main/java", ".java")) {
            var source = Files.readString(file);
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
        assertThat(listed).hasSize(6).isEqualTo(expected);
        var env = Files.readString(Path.of("../.env.example"));
        assertThat(listed).allSatisfy(token -> assertThat(env).contains("\n" + token.split(" ")[1] + "=change-me\n"));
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
                .getSchema(read("events/" + schema + ".schema.json"), InputFormat.JSON)
                .validate(json, InputFormat.JSON).stream().map(Object::toString).toList();
    }

    private static String read(String file) throws IOException {
        return Files.readString(CONTRACTS.resolve(file));
    }

    private static String text(JsonNode node, String field) {
        return node.required(field).asString();
    }
}
