package com.engineeringwithspringboot.ml.featureengineering.model;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.util.Map;

/**
 * The logistic regression Python trained, exported with skl2onnx, run by ONNX Runtime inside the JVM.
 * Input {@code X}: float32[1, columns]; output {@code probabilities}: [P(kept), P(taken down)].
 */
public final class TakedownModel implements AutoCloseable {

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final int columns;

    public TakedownModel(byte[] onnx, int columns) throws OrtException {
        this.session = env.createSession(onnx, new OrtSession.SessionOptions());
        this.columns = columns;
    }

    /** The probability that moderators take the post down. */
    public double score(float[] row) {
        if (row.length != columns) {
            throw new IllegalArgumentException("model takes " + columns + " columns, got " + row.length);
        }
        try (OnnxTensor x = OnnxTensor.createTensor(env, new float[][] {row});
             OrtSession.Result result = session.run(Map.of("X", x))) {
            float[][] probabilities = (float[][]) result.get("probabilities").orElseThrow().getValue();
            return probabilities[0][1];
        } catch (OrtException e) {
            throw new IllegalStateException("ONNX Runtime failed to score", e);
        }
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }
}
