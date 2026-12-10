package com.engineeringwithspringboot.vectordatabases.embed;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.onnx.bgesmallenv15.BgeSmallEnV15EmbeddingModel;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * BAAI's bge-small-en-v1.5, episode 8's "new model": 384 dimensions like all-MiniLM-L6-v2, unit length, in-process.
 * Same shape, different space: its vectors and MiniLM's are not comparable, and Postgres has no way to know.
 */
@Component
public class BgeSmall implements Embedder {

    public static final String MODEL = "bge-small-en-v1.5";

    private final BgeSmallEnV15EmbeddingModel model = new BgeSmallEnV15EmbeddingModel();

    @Override
    public String model() {
        return MODEL;
    }

    @Override
    public float[] embed(String text) {
        return model.embed(text).content().vector();
    }

    @Override
    public List<float[]> embedAll(List<String> texts) {
        return model.embedAll(texts.stream().map(TextSegment::from).toList()).content().stream()
                .map(e -> e.vector()).toList();
    }
}
