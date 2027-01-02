package com.engineeringwithspringboot.showcase.instagram.post.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The contracts folder, and whether an answer has exactly the fields that it gives them, all the way down. */
public final class Contract {

    private static final JsonNode PUBLIC = Api.JSON.valueToTree(yaml("openapi/public-api.yaml"));
    private static final JsonNode INTERNAL = Api.JSON.valueToTree(yaml("openapi/internal-api.yaml"));

    private Contract() {
    }

    public static JsonNode publicApi() {
        return PUBLIC;
    }

    public static JsonNode vectors(String name) {
        return Api.JSON.readTree(read("vectors/" + name + ".json")).required("cases");
    }

    public static String example(String name) {
        return read("examples/" + name + ".json");
    }

    /** {@code path} and {@code method} as the contract writes them. */
    public static void fits(String method, String path, Api.Reply answer) {
        var api = path.startsWith("/internal") ? INTERNAL : PUBLIC;
        var operation = api.required("paths").required(path).required(method);
        var response = operation.required("responses").path(Integer.toString(answer.status()));
        assertThat(response.isMissingNode()).as("%s %s may answer %d: %s", method, path, answer.status(), answer.body()).isFalse();
        if (response.has("$ref")) {
            response = api.at(response.required("$ref").asString().substring(1));
        }
        var content = response.path("content");
        if (!content.isEmpty()) {
            fits(path, api, content.iterator().next().required("schema"), answer.body());
        }
    }

    private static void fits(String where, JsonNode api, JsonNode schema, JsonNode value) {
        if (schema.has("$ref")) {
            var ref = schema.required("$ref").asString();
            var target = ref.startsWith("public-api.yaml") ? PUBLIC : api;
            fits(where, target, target.at(ref.substring(ref.indexOf('#') + 1)), value);
        } else if (schema.has("allOf")) {
            var all = Api.JSON.createObjectNode();
            schema.required("allOf").forEach(part -> {
                var resolved = part.has("$ref") ? api.at(part.required("$ref").asString().substring(1)) : part;
                all.withObjectProperty("properties").setAll((ObjectNode) resolved.required("properties"));
                all.withArrayProperty("required").addAll((ArrayNode) resolved.required("required"));
            });
            fits(where, api, all, value);
        } else if (schema.has("oneOf")) {                                   // a run's yes and no, which "start" tells apart
            var matching = schema.required("oneOf").valueStream().filter(part -> part.at("/properties/start/const").equals(value.required("start")))
                    .toList();
            assertThat(matching).as("%s is one of two: %s", where, value).hasSize(1);
            fits(where, api, matching.getFirst(), value);
        } else if (value.isNull()) {
            assertThat(schema.path("type").toString()).as("%s may be null", where).contains("null");
        } else if (schema.has("properties")) {
            var required = schema.path("required").valueStream().map(JsonNode::asString).toList();
            assertThat(value.propertyNames()).as(where).containsAll(required);
            var known = new ArrayList<>(schema.required("properties").propertyNames());
            if (known.contains("code")) {
                known.addAll(List.of("type", "title", "missing", "errors"));       // a problem's own, in the other file
            }
            assertThat(known).as(where).containsAll(value.propertyNames());
            value.properties().stream().filter(field -> schema.required("properties").has(field.getKey())).forEach(field ->
                    fits(where + "." + field.getKey(), api, schema.required("properties").required(field.getKey()), field.getValue()));
        } else if (schema.has("items")) {
            assertThat(value.isArray()).as(where).isTrue();
            value.forEach(item -> fits(where + "[]", api, schema.required("items"), item));
        } else if (schema.has("enum")) {
            assertThat(schema.required("enum").valueStream().toList()).as(where).contains(value);
        } else if (schema.has("const")) {
            assertThat(value).as(where).isEqualTo(schema.required("const"));
        } else {
            var types = schema.path("type").isArray() ? schema.required("type").valueStream().map(JsonNode::asString).toList()
                    : List.of(schema.path("type").asString(""));
            assertThat(types.contains("string") && value.isString() || types.contains("integer") && value.isIntegralNumber()
                    || types.contains("number") && value.isNumber() || types.contains("boolean") && value.isBoolean()
                    || types.equals(List.of(""))).as("%s is %s: %s", where, types, value).isTrue();
            if (schema.has("pattern")) {
                assertThat(value.asString()).as(where).containsPattern(schema.required("pattern").asString());
            }
        }
    }

    private static Object yaml(String file) {
        return new Yaml().load(read(file));
    }

    public static String read(String file) {
        try {
            return Files.readString(Path.of("../contracts", file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
