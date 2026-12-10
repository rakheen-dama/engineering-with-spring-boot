package com.engineeringwithspringboot.vectordatabases.embed;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.onnx.allminilml6v2.AllMiniLmL6V2EmbeddingModel;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * sentence-transformers' all-MiniLM-L6-v2: 384 dimensions, unit length. It runs in this JVM through ONNX Runtime; the
 * model file is inside the jar, so there is no network call and no API key. A hosted model (OpenAI, Cohere, ...) would
 * sit behind the same interface.
 */
@Component
public class MiniLm implements Embedder {

    public static final String MODEL = "all-minilm-l6-v2";

    private final AllMiniLmL6V2EmbeddingModel model = new AllMiniLmL6V2EmbeddingModel();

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
        var segments = texts.stream().map(TextSegment::from).toList();
        return model.embedAll(segments).content().stream().map(e -> e.vector()).toList();
    }
}
