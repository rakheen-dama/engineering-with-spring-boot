package com.engineeringwithspringboot.ml.harmfulcontent.support;

import java.io.IOException;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reading the files train exported to build/ml/test (on the test classpath under ml/). */
final class Json {

    private Json() {
    }

    static JsonNode read(String path) throws IOException {
        try (var in = new ClassPathResource(path).getInputStream()) {
            return JsonMapper.builder().build().readTree(in);
        }
    }

    /** Shortest-decimal float32 values, as train wrote them: each parses back to the same float32. */
    static float[] floats(JsonNode array) {
        float[] out = new float[array.size()];
        for (int i = 0; i < out.length; i++) out[i] = (float) array.get(i).asDouble();
        return out;
    }
}
