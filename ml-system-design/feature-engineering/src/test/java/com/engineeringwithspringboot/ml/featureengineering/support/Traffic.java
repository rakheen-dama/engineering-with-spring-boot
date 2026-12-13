package com.engineeringwithspringboot.ml.featureengineering.support;

import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** build/ml/test/traffic.json: test-week posts in upload order, inputs as served at T, and Python's scores. */
public record Traffic(List<RawInputs> inputs, double[] scores) {

    public static Traffic load() throws IOException {
        JsonNode root = JsonMapper.builder().build().readTree(new ClassPathResource("ml/traffic.json").getInputStream());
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
