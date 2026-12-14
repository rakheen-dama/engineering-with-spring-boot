package com.engineeringwithspringboot.ml.featureengineering.support;

import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test-week posts in upload order, inputs as served at T, and Python's scores: build/ml/test/traffic.json (the
 * served model's own world, seed 7) and traffic-sweep.json (worlds with seeds 0-4, scored by the same model).
 */
public record Traffic(List<RawInputs> inputs, double[] scores) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static Traffic load() throws IOException {
        return parse(JSON.readTree(new ClassPathResource("ml/traffic.json").getInputStream()));
    }

    /** Every traffic set by the seed of the world it came from: 7 first, then the sweep. */
    public static Map<String, Traffic> all() throws IOException {
        var out = new LinkedHashMap<String, Traffic>();
        out.put("7", load());
        JSON.readTree(new ClassPathResource("ml/traffic-sweep.json").getInputStream())
                .properties().forEach(e -> out.put(e.getKey(), parse(e.getValue())));
        return out;
    }

    private static Traffic parse(JsonNode root) {
        int n = root.get("scores").size();
        var rows = new ArrayList<HashMap<String, Double>>();
        for (int i = 0; i < n; i++) rows.add(new HashMap<>());
        root.get("inputs").properties().forEach(e -> {
            for (int i = 0; i < n; i++) rows.get(i).put(e.getKey(), e.getValue().get(i).asDouble());
        });
        double[] scores = root.get("scores").valueStream().mapToDouble(JsonNode::asDouble).toArray();
        return new Traffic(rows.stream().map(RawInputs::new).toList(), scores);
    }
}
