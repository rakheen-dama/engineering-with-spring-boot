package com.engineeringwithspringboot.showcase.topk.loaningest.support;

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
import tools.jackson.databind.json.JsonMapper;

/** The contracts folder. */
public final class Contract {

    public static final JsonMapper JSON = JsonMapper.builder().build();

    private Contract() {
    }

    public static JsonNode handingIn() {
        return JSON.valueToTree(new Yaml().load(read("openapi/handing-in.yaml")));
    }

    public static JsonNode vectors(String name) {
        return JSON.readTree(read("vectors/" + name + ".json"));
    }

    public static String example(String name) {
        return read("examples/" + name + ".json");
    }

    /** What is wrong with this JSON, by {@code events/<schema>.schema.json}. */
    public static List<String> faults(String schema, String json) {
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(read("events/" + schema + ".schema.json"), InputFormat.JSON).validate(json, InputFormat.JSON)
                .stream().map(Object::toString).toList();
    }

    public static String read(String file) {
        try {
            return Files.readString(Path.of("../contracts", file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
