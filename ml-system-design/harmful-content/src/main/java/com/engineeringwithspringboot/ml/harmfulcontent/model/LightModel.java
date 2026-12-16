package com.engineeringwithspringboot.ml.harmfulcontent.model;

import ai.onnxruntime.OrtException;
import java.util.Map;

/**
 * The light model (light.onnx): a linear model distilled from the heavy model's harm logit (episode 11). It reads the
 * raw content vectors and the same columns, with no encoder: [text, image, columns] -> an estimate of the harm logit.
 */
public final class LightModel extends OnnxModel {

    public LightModel(byte[] onnx) throws OrtException {
        super(onnx);
    }

    public double score(float[] text, float[] image, float[] other) {
        float[] x = new float[text.length + image.length + other.length];
        System.arraycopy(text, 0, x, 0, text.length);
        System.arraycopy(image, 0, x, text.length, image.length);
        System.arraycopy(other, 0, x, text.length + image.length, other.length);
        return run(Map.of("X", x), "variable")[0];
    }
}
