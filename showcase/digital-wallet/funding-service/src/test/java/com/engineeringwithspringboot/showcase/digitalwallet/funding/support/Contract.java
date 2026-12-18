package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/** Answers have exactly the fields that contracts/openapi/public-api.yaml gives them. */
public final class Contract {

    private static final Map<String, Map<String, Object>> SCHEMAS = schemas();

    private Contract() {
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> schemas() {
        try (var file = Files.newBufferedReader(Path.of("../contracts/openapi/public-api.yaml"))) {
            Map<String, Map<String, Map<String, Map<String, Object>>>> all = new Yaml().load(file);
            return all.get("components").get("schemas");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @SuppressWarnings("unchecked")
    public static void fits(String schema, JsonNode answer) {
        assertThat(answer.propertyNames()).as(schema)
                .containsExactlyInAnyOrderElementsOf((List<String>) SCHEMAS.get(schema).get("required"));
    }
}
