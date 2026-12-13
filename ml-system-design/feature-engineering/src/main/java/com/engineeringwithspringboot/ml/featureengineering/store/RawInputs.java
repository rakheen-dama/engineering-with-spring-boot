package com.engineeringwithspringboot.ml.featureengineering.store;

import java.util.HashMap;
import java.util.Map;

/** A post's inputs at time T, keyed by the spec's input names. A missing key is an absent input. */
public record RawInputs(Map<String, Double> values) {

    public RawInputs {
        values = Map.copyOf(values);
    }

    public Double get(String input) {
        return values.get(input);
    }

    /** A copy with one input replaced; {@code null} makes it absent. */
    public RawInputs with(String input, Double value) {
        var copy = new HashMap<>(values);
        if (value == null) copy.remove(input);
        else copy.put(input, value);
        return new RawInputs(copy);
    }
}
