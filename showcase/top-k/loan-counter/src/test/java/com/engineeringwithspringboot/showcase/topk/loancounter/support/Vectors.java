package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.provider.Arguments;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The contracts' test vectors. */
public final class Vectors {

    private static final JsonMapper JSON = new JsonMapper();

    private Vectors() {
    }

    public static JsonNode file(String name) {
        return JSON.readTree(Path.of("../contracts/vectors/" + name + ".json").toFile());
    }

    /** One part of a file, for {@code @MethodSource}: each case under its name, or as it is written. */
    public static List<Arguments> cases(String file, String part) {
        return StreamSupport.stream(file(file).required(part).spliterator(), false)
                .map(one -> Arguments.of(Named.of(one.path("name").asString(one.toString()), one))).toList();
    }
}
