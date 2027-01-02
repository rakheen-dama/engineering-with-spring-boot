package com.engineeringwithspringboot.showcase.instagram.contracts;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reading ../contracts. */
final class Contracts {

    static final Path FOLDER = Path.of("../contracts");
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final List<String> SERVICES = List.of("gateway", "post-service", "follow-service", "feed-service", "processing-service");

    private Contracts() {
    }

    static String read(String file) throws IOException {
        return Files.readString(FOLDER.resolve(file));
    }

    static JsonNode json(String file) throws IOException {
        return JSON.readTree(read(file));
    }

    /** What is under this heading of a page, up to the next one of the same level or a higher one. */
    static String section(String file, String heading) throws IOException {
        var page = read(file);
        int from = page.indexOf("\n" + heading + "\n");
        if (from < 0) {
            throw new AssertionError(file + " has no \"" + heading + "\"");
        }
        int level = heading.indexOf(' ');
        var next = Pattern.compile("^#{1," + level + "} ", Pattern.MULTILINE).matcher(page);
        return next.find(from + heading.length() + 2) ? page.substring(from, next.start()) : page.substring(from);
    }

    static List<MatchResult> all(String pattern, String text) {
        return Pattern.compile(pattern, Pattern.MULTILINE).matcher(text).results().toList();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Map<String, Object>> paths(String api) throws IOException {
        Map<String, Object> file = new Yaml().load(read("openapi/" + api + ".yaml"));
        return (Map<String, Map<String, Object>>) file.get("paths");
    }

    /** One of the OpenAPI file's schemas as a JSON schema of its own: OpenAPI 3.1's are JSON Schema 2020-12. */
    static String apiSchema(String api, String name) throws IOException {
        JsonNode file = JSON.valueToTree(new Yaml().load(read("openapi/" + api + ".yaml")));
        var schema = JSON.createObjectNode().put("$ref", "#/components/schemas/" + name);
        schema.set("components", file.get("components"));
        return schema.toString();
    }

    static String fileSchema(String name) throws IOException {
        return read("schemas/" + name + ".schema.json");
    }

    static List<String> errors(String schema, String json) {
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schema, InputFormat.JSON)
                .validate(json, InputFormat.JSON).stream().map(Object::toString).toList();
    }

    static Path yaml(String service) {
        return Path.of("..", service, "src/main/resources", service + ".yaml");
    }

    static Map<String, Object> config(String service) throws IOException {
        return new Yaml().load(Files.readString(yaml(service)));
    }
}
