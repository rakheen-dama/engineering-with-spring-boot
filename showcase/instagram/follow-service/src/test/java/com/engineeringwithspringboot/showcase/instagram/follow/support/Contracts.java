package com.engineeringwithspringboot.showcase.instagram.follow.support;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/** What ../contracts says against an answer or a message of ours. */
public final class Contracts {

    private static final Path FOLDER = Path.of("../contracts");

    private Contracts() {
    }

    public static String read(String file) {
        try {
            return Files.readString(FOLDER.resolve(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static JsonNode json(String file) {
        return Api.JSON.readTree(read(file));
    }

    /** What is wrong with a message, by {@code schemas/<name>.schema.json}. */
    public static List<String> message(String name, String json) {
        return errors(read("schemas/" + name + ".schema.json"), json);
    }

    /** What is wrong with an answer, by this operation's 200 in {@code openapi/<api>.yaml}. */
    public static List<String> answer(String api, String operationId, JsonNode answer) {
        var file = api(api);
        var response = operation(file, operationId).at("/responses/200");
        if (response.has("$ref")) {
            response = file.at(response.get("$ref").asString().substring(1));
        }
        var schema = Api.JSON.createObjectNode();
        schema.set("allOf", Api.JSON.createArrayNode().add(response.at("/content/application~1json/schema")));
        schema.set("components", file.get("components"));
        return errors(schema.toString(), answer.toString());
    }

    /** One of the schemas of {@code openapi/<api>.yaml}. */
    public static JsonNode schema(String api, String name) {
        return api(api).at("/components/schemas/" + name);
    }

    private static JsonNode api(String name) {
        return Api.JSON.valueToTree(new Yaml().load(read("openapi/" + name + ".yaml")));
    }

    private static JsonNode operation(JsonNode file, String id) {
        for (var path : file.get("paths")) {
            for (var operation : path) {
                if (id.equals(operation.path("operationId").asString(null))) {
                    return operation;
                }
            }
        }
        throw new AssertionError("no operation " + id);
    }

    private static List<String> errors(String schema, String json) {
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schema, InputFormat.JSON)
                .validate(json, InputFormat.JSON).stream().map(Object::toString).toList();
    }
}
