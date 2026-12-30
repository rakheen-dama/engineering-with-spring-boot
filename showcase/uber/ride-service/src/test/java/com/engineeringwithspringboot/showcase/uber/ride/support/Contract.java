package com.engineeringwithspringboot.showcase.uber.ride.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/** The contracts folder, and whether an answer has exactly the fields that it gives them, all the way down. */
public final class Contract {

    private static final JsonNode API = Api.JSON.valueToTree(yaml("openapi/public-api.yaml"));
    private static final JsonNode INTERNAL = Api.JSON.valueToTree(yaml("openapi/internal-api.yaml"));

    private Contract() {
    }

    public static JsonNode publicApi() {
        return API;
    }

    public static JsonNode vectors(String name) {
        return Api.JSON.readTree(read("vectors/" + name + ".json"));
    }

    public static String example(String name) {
        return read("examples/" + name + ".json");
    }

    /** {@code path} and {@code method} as the contract writes them. */
    public static void fits(String method, String path, Api.Reply answer) {
        fits(API, method, path, answer);
    }

    public static void fitsInternal(String method, String path, Api.Reply answer) {
        fits(INTERNAL, method, path, answer);
    }

    private static void fits(JsonNode api, String method, String path, Api.Reply answer) {
        var operation = api.required("paths").required(path).required(method);
        var response = resolve(api, operation.required("responses").path(Integer.toString(answer.status())));
        assertThat(response.isMissingNode()).as("%s %s may answer %d: %s", method, path, answer.status(), answer.body()).isFalse();
        if (answer.status() >= 400) {
            fits(API, "problem", API.at("/components/responses/Problem/content/application~1problem+json/schema"), answer.body());
        } else if (response.has("content")) {
            fits(api, path, response.at("/content/application~1json/schema"), answer.body());
        }
    }

    private static void fits(JsonNode api, String where, JsonNode schema, JsonNode value) {
        if (schema.has("$ref")) {
            fits(api, where, api.at(schema.required("$ref").asString().substring(1)), value);
        } else if (schema.has("allOf")) {
            fits(api, where, merged(schema), value);
        } else if (schema.has("oneOf")) {
            if (!value.isNull()) {
                fits(api, where, schema.required("oneOf").get(0), value);
            }
        } else if (value.isNull()) {
            assertThat(schema.path("type").toString()).as("%s may be null", where).contains("null");
        } else if (schema.has("properties")) {
            var required = schema.required("required").valueStream().map(JsonNode::asString).toList();
            assertThat(value.propertyNames()).as(where).containsAll(required);
            assertThat(schema.required("properties").propertyNames()).as(where).containsAll(value.propertyNames());
            value.properties().forEach(field ->
                    fits(api, where + "." + field.getKey(), schema.required("properties").required(field.getKey()), field.getValue()));
        } else if (schema.has("items")) {
            assertThat(value.isArray()).as(where).isTrue();
            value.forEach(item -> fits(api, where + "[]", schema.required("items"), item));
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

    public static JsonNode resolve(JsonNode node) {
        return resolve(API, node);
    }

    private static JsonNode resolve(JsonNode api, JsonNode node) {
        return node.has("$ref") ? api.at(node.required("$ref").asString().substring(1)) : node;
    }

    /** The fields of all the parts together. */
    public static JsonNode merged(JsonNode schema) {
        var properties = Api.JSON.createObjectNode();
        var required = Api.JSON.createArrayNode();
        schema.required("allOf").forEach(part -> {
            var resolved = resolve(part);
            resolved.required("properties").properties().forEach(field -> properties.set(field.getKey(), field.getValue()));
            resolved.required("required").forEach(required::add);
        });
        var all = Api.JSON.createObjectNode();
        all.set("properties", properties);
        all.set("required", required);
        return all;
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
