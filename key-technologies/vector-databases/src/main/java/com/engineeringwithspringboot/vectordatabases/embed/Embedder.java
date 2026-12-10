package com.engineeringwithspringboot.vectordatabases.embed;

import java.util.List;

/**
 * A text embedding model: text in, a fixed-length vector out. To the database it is just numbers; which model made
 * them is something only the application knows (episode 8).
 */
public interface Embedder {

    /** The model's name, as the application records it next to each vector. */
    String model();

    float[] embed(String text);

    default List<float[]> embedAll(List<String> texts) {
        return texts.stream().map(this::embed).toList();
    }
}
