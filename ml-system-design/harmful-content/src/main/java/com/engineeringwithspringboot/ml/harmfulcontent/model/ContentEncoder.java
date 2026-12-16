package com.engineeringwithspringboot.ml.harmfulcontent.model;

import ai.onnxruntime.OrtException;
import java.util.Map;

/**
 * The heavy model's content towers (encoder.onnx): text and image vectors in, the content embedding out. In a
 * real system this is the expensive part (a vision transformer and a text encoder); it reads only the content, so its
 * output can be cached by content hash (episode 11b). Counts its runs in {@link ModelCalls}.
 */
public final class ContentEncoder extends OnnxModel {

    private final ModelCalls calls;

    public ContentEncoder(byte[] onnx, ModelCalls calls) throws OrtException {
        super(onnx);
        this.calls = calls;
    }

    public float[] encode(float[] text, float[] image) {
        calls.encoder();
        return run(Map.of("text", text, "image", image), "embedding");
    }
}
