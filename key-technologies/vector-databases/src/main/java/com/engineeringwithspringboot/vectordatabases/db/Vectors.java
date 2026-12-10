package com.engineeringwithspringboot.vectordatabases.db;

import java.util.Arrays;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** pgvector's text form, {@code [0.1,0.2,...]}: how vectors travel through JDBC here (cast with {@code ?::vector}). */
public final class Vectors {

    private Vectors() {
    }

    public static String literal(float[] vector) {
        return IntStream.range(0, vector.length).mapToObj(i -> Float.toString(vector[i]))
                .collect(Collectors.joining(",", "[", "]"));
    }

    public static float[] parse(String literal) {
        var parts = literal.substring(1, literal.length() - 1).split(",");
        var vector = new float[parts.length];
        for (int i = 0; i < parts.length; i++) vector[i] = Float.parseFloat(parts[i]);
        return vector;
    }

    public static String toString(float[] vector) {
        return Arrays.toString(Arrays.copyOf(vector, Math.min(4, vector.length))) + "...";
    }
}
