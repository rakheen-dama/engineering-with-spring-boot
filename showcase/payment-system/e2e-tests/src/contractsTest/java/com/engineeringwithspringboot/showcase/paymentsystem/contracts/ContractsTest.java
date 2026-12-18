package com.engineeringwithspringboot.showcase.paymentsystem.contracts;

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
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The contracts as files: they parse, their examples fit their schemas, their test vectors hold with Java's crypto (they
 * were made with Node's), and the table of error codes lists exactly the codes the services have.
 */
class ContractsTest {

    private static final Path CONTRACTS = Path.of("../contracts");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> SERVICES = Set.of("gateway", "payment-service", "card-vault",
            "reconciliation-service", "webhook-service", "card-network", "demo-shop");

    @ParameterizedTest
    @ValueSource(strings = {"merchant-api", "dashboard-api", "demo-api", "internal-api"})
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
        }));
    }

    @ParameterizedTest
    @CsvSource({"payment-change, change-intent-created", "payment-change, change-transaction-succeeded",
            "webhook-event, webhook-succeeded"})
    void examplesFitTheirSchemas(String schema, String example) throws IOException {
        assertThat(errors(schema, read("events/examples/" + example + ".json"))).isEmpty();
    }

    @Test
    void theSchemasRefuseWhatTheyShould() throws IOException {
        var change = read("events/examples/change-transaction-succeeded.json");
        assertThat(errors("payment-change", change.replace("\"status\": \"succeeded\"", "\"status\": \"paid\""))).isNotEmpty();
        assertThat(errors("payment-change", change.replace("\"amount\": 2499", "\"amount\": \"2499\""))).isNotEmpty();
        var webhook = read("events/examples/webhook-succeeded.json");
        assertThat(errors("webhook-event", webhook.replace("evt_", "event-"))).isNotEmpty();
    }

    @Test
    void requestSignatureVectorsHold() throws Exception {
        var vectors = JSON.readTree(read("vectors/request-signature.json"));
        for (var v : vectors.get("requests")) {
            var canonical = String.join("\n", text(v, "timestamp"), text(v, "nonce"), text(v, "method"), text(v, "target"),
                    v.get("idempotencyKey").isNull() ? "" : text(v, "idempotencyKey"), sha256(text(v, "body")));

            assertThat(canonical).as(text(v, "name")).isEqualTo(text(v, "canonicalRequest"));
            assertThat("v1=" + hmac(text(vectors, "secretKey"), canonical)).as(text(v, "name"))
                    .isEqualTo(text(v, "signature"));
        }
        assertThat(read("signing.md")).contains(text(vectors.get("requests").get(0), "canonicalRequest"),
                text(vectors.get("requests").get(0), "signature"));
    }

    @Test
    void webhookSignatureVectorHolds() throws Exception {
        var v = JSON.readTree(read("vectors/webhook-signature.json"));
        var body = text(v, "body");
        var t = v.get("timestamp").asLong();

        assertThat("evt_" + sha256(text(v, "paymentIntent") + "|" + v.get("lsn").asLong()).substring(0, 24))
                .isEqualTo(text(v, "eventId"));
        assertThat("t=" + t + ",v1=" + hmac(text(v, "secret"), t + "." + body))
                .isEqualTo(text(v.get("headers"), "Copperbell-Signature"));
        assertThat(errors("webhook-event", body)).isEmpty();
    }

    @Test
    void encryptedCardVectorDecryptsWithTheParametersTheContractNames() throws Exception {
        var v = JSON.readTree(read("vectors/encrypted-card.json"));
        var key = KeyFactory.getInstance("RSA").generatePrivate(
                new PKCS8EncodedKeySpec(Base64.getDecoder().decode(text(v, "privateKeyPkcs8Base64"))));
        var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
        cipher.init(Cipher.DECRYPT_MODE, key,
                new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));

        var ciphertext = Base64.getDecoder().decode(text(v.get("request").get("encryptedCard"), "ciphertext"));
        assertThat(new String(cipher.doFinal(ciphertext), UTF_8)).isEqualTo(text(v, "plaintext"));
        assertThat(JSON.readTree(text(v, "plaintext")).propertyNames())
                .containsExactly("number", "expMonth", "expYear", "cvc", "issuedAt");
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
        var literal = Pattern.compile("\"((?:[a-z]+-)+[a-z]+|busy|csrf|unexpected)\"");
        var inCode = new TreeSet<String>();
        for (var service : SERVICES) {
            try (Stream<Path> files = Files.walk(Path.of("..", service, "src/main/java"))) {
                for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    var source = Files.readString(file);
                    var name = file.getFileName().toString();
                    if (name.equals("Refused.java")) {
                        constant.matcher(source).results()
                                .forEach(m -> inCode.add(m.group(1).toLowerCase().replace('_', '-')));
                    } else if (List.of("ApiErrors.java", "CallerTokens.java", "UpstreamErrors.java", "SecurityConfig.java")
                            .contains(name)) {
                        literal.matcher(source).results().forEach(m -> inCode.add(m.group(1)));
                    } else if (List.of("BodyLimit.java", "PlainPaths.java", "ProblemReportValve.java").contains(name)) {
                        Pattern.compile("\\\\\"code\\\\\":\\\\\"([a-z-]+)|(?:return|->) \"([a-z-]+)\"").matcher(source)
                                .results().forEach(m -> inCode.add(m.group(1) != null ? m.group(1) : m.group(2)));
                        Pattern.compile("-> status < 500 \\? \"([a-z-]+)\"").matcher(source).results()
                                .forEach(m -> inCode.add(m.group(1)));
                    }
                }
            }
        }
        assertThat(listed).isEqualTo(inCode);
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

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8)));
    }

    private static String hmac(String key, String text) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(text.getBytes(UTF_8)));
    }
}
