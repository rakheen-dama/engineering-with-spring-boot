package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/**
 * Holds an answer against contracts/openapi: the part of JSON Schema those files use. A 2xx answer has every required
 * field and none that the contract doesn't name; any other is a problem with a code.
 */
final class Contract {

    private static final Map<String, Object> PUBLIC = read("public-api.yaml");
    private static final Map<String, Object> POSTINGS = read("postings-api.yaml");

    private Contract() {
    }

    static void check(String method, String path, int status, JsonNode body) {
        if (status >= 300) {
            fits(body, at(PUBLIC, "components", "schemas", "Problem"), "problem", false);
            return;
        }
        var api = path.startsWith("/internal") ? POSTINGS : PUBLIC;
        Map<String, Object> paths = at(api, "paths");
        var template = paths.keySet().stream().filter(candidate -> path.matches(candidate.replaceAll("\\{\\w+}", "[^/]+")))
                .findFirst().orElseThrow(() -> new AssertionError("not in the contract: " + path));
        Map<String, Object> responses = at(paths, template, method.toLowerCase(), "responses");
        assertThat(responses).as(method + " " + template + " answers").containsKey(String.valueOf(status));
        Map<String, Object> response = resolved(at(responses, String.valueOf(status)), api);
        fits(body, at(response, "content", "application/json", "schema"), template, true);
    }

    private static void fits(JsonNode value, Map<String, Object> unresolved, String where, boolean closed) {
        var schema = resolved(unresolved, PUBLIC);
        if (schema.get("oneOf") instanceof List<?> options) {
            AssertionError last = null;
            for (var option : options) {
                try {
                    fits(value, cast(option), where, closed);
                    return;
                } catch (AssertionError e) {
                    last = e;
                }
            }
            throw last;
        }
        if (schema.get("type") != null) {
            var allowed = schema.get("type") instanceof List<?> several ? several : List.of(schema.get("type"));
            assertThat(allowed.toString()).as("type of " + where + ", which is " + value).contains(type(value));
        }
        if (schema.get("enum") instanceof List<?> values) {
            assertThat(values.stream().map(String::valueOf)).as(where).contains(value.isNull() ? "null" : value.asString());
        }
        if (schema.get("pattern") instanceof String pattern && value.isString()) {
            assertThat(value.asString()).as(where).containsPattern(pattern);
        }
        if (schema.get("minimum") instanceof Number minimum && value.isNumber()) {
            assertThat(value.asLong()).as(where).isGreaterThanOrEqualTo(minimum.longValue());
        }
        if (value.isArray()) {
            if (schema.get("maxItems") instanceof Integer most) {
                assertThat(value.size()).as("length of " + where).isLessThanOrEqualTo(most);
            }
            value.forEach(item -> fits(item, at(schema, "items"), where + "[]", closed));
        }
        if (value.isObject() && schema.get("properties") != null) {
            Map<String, Object> properties = at(schema, "properties");
            if (schema.get("required") instanceof List<?> required) {
                assertThat(value.propertyNames()).as("fields of " + where).containsAll(required.stream().map(String::valueOf).toList());
            }
            for (var field : value.properties()) {
                if (properties.containsKey(field.getKey())) {
                    fits(field.getValue(), at(properties, field.getKey()), where + "." + field.getKey(), closed);
                } else {
                    assertThat(closed).as(where + " has a field the contract doesn't name: " + field.getKey()).isFalse();
                }
            }
        }
    }

    private static String type(JsonNode value) {
        return value.isNull() ? "null" : value.isString() ? "string" : value.isBoolean() ? "boolean" : value.isArray() ? "array"
                : value.isObject() ? "object" : value.isIntegralNumber() ? "integer" : "number";
    }

    /** {@code $ref}s into the public API's file lead there, whichever file they are in. */
    private static Map<String, Object> resolved(Map<String, Object> schema, Map<String, Object> file) {
        if (!(schema.get("$ref") instanceof String ref)) {
            return schema;
        }
        var target = ref.startsWith("public-api.yaml") ? PUBLIC : file;
        return resolved(at(target, ref.substring(ref.indexOf('#') + 2).split("/")), target);
    }

    private static Map<String, Object> at(Map<String, Object> from, String... keys) {
        var current = from;
        for (var key : keys) {
            assertThat(current).containsKey(key);
            current = cast(current.get(key));
        }
        return current;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object map) {
        return (Map<String, Object>) map;
    }

    private static Map<String, Object> read(String file) {
        try {
            return new Yaml().load(Files.readString(Path.of("../contracts/openapi/" + file)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
