package com.engineeringwithspringboot.ml.harmfulcontent.model;

import ai.onnxruntime.OrtException;
import java.util.Map;

/**
 * The heavy model's head (head.onnx): the content embedding plus the creator and behaviour columns, through a
 * shared layer, to every head training had (harm, the four policies, report and negative-reaction rates). Serving
 * uses only the harm logit, the first output. Cheap next to the encoder: it is what re-scoring re-runs.
 */
public final class HarmHead extends OnnxModel {

    public HarmHead(byte[] onnx) throws OrtException {
        super(onnx);
    }

    public double harmLogit(float[] embedding, float[] other) {
        return run(Map.of("embedding", embedding, "other", other), "logits")[0];
    }
}
