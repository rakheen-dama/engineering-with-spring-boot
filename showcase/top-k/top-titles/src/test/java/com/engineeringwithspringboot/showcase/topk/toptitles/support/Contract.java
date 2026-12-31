package com.engineeringwithspringboot.showcase.topk.toptitles.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/** The contracts folder, and whether an answer has exactly the fields that it gives them, all the way down. */
public final class Contract {

    private static final JsonNode API = Api.JSON.valueToTree(yaml("openapi/board.yaml"));

    private Contract() {
    }

    public static JsonNode api() {
        return API;
    }

    public static JsonNode vectors(String name) {
        return Api.JSON.readTree(read("vectors/" + name + ".json"));
    }

    public static String example(String name) {
        return read("examples/" + name + ".json");
    }

    /** A service as compose.yaml has it. */
    public static Map<String, Object> compose(String service) {
        Map<String, Map<String, Map<String, Object>>> compose = new Yaml().load(read("../compose.yaml"));
        return compose.get("services").get(service);
    }

    /** {@code path} and {@code method} as the contract writes them. */
    public static void fits(String method, String path, Api.Reply answer) {
        var operation = API.required("paths").required(path).required(method);
        var response = resolved(operation.required("responses").path(Integer.toString(answer.status())));
        assertThat(response.isMissingNode()).as("%s %s may answer %d: %s", method, path, answer.status(), answer.body()).isFalse();
        if (answer.status() >= 400) {
            fits("problem", API.at("/components/responses/Problem/content/application~1problem+json/schema"), answer.body());
        } else if (response.has("content")) {
            fits(path, response.at("/content/application~1json/schema"), answer.body());
        }
    }

    private static JsonNode resolved(JsonNode node) {
        return node.has("$ref") ? API.at(node.required("$ref").asString().substring(1)) : node;
    }

    private static void fits(String where, JsonNode schema, JsonNode value) {
        if (schema.has("$ref") || schema.has("allOf")) {
            fits(where, whole(schema), value);
        } else if (schema.has("oneOf")) {
            if (!value.isNull()) {
                fits(where, schema.required("oneOf").get(0), value);
            }
        } else if (value.isNull()) {
            assertThat(schema.path("type").toString()).as("%s may be null", where).contains("null");
        } else if (schema.has("properties")) {
            var required = schema.required("required").valueStream().map(JsonNode::asString).toList();
            assertThat(value.propertyNames()).as(where).containsAll(required);
            assertThat(schema.required("properties").propertyNames()).as(where).containsAll(value.propertyNames());
            value.properties().forEach(field ->
                    fits(where + "." + field.getKey(), schema.required("properties").required(field.getKey()), field.getValue()));
        } else if (schema.has("items")) {
            assertThat(value.isArray()).as(where).isTrue();
            value.forEach(item -> fits(where + "[]", schema.required("items"), item));
        } else if (schema.has("enum")) {
            assertThat(schema.required("enum").valueStream().toList()).as(where).contains(value);
        } else {
            var types = schema.path("type").isArray() ? schema.required("type").valueStream().map(JsonNode::asString).toList()
                    : List.of(schema.path("type").asString(""));
            assertThat(types.contains("string") && value.isString() || types.contains("integer") && value.isIntegralNumber()
                    || types.contains("number") && value.isNumber() || types.contains("boolean") && value.isBoolean()
                    || types.equals(List.of(""))).as("%s is %s: %s", where, types, value).isTrue();
        }
    }

    /** Follows references, and makes one of the parts of an {@code allOf}. */
    public static JsonNode whole(JsonNode schema) {
        while (schema.has("$ref")) {
            schema = API.at(schema.required("$ref").asString().substring(1));
        }
        if (!schema.has("allOf")) {
            return schema;
        }
        var whole = Api.JSON.createObjectNode();
        var properties = whole.putObject("properties");
        var required = whole.putArray("required");
        schema.required("allOf").forEach(part -> {
            part = whole(part);
            part.required("properties").properties().forEach(field -> properties.set(field.getKey(), field.getValue()));
            part.required("required").forEach(required::add);
        });
        return whole;
    }

    private static Object yaml(String file) {
        return new Yaml().load(read(file));
    }

    private static String read(String file) {
        try {
            return Files.readString(Path.of("../contracts", file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
