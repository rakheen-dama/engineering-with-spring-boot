package com.engineeringwithspringboot.ml.harmfulcontent.model;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.util.LinkedHashMap;
import java.util.Map;

/** A graph Python exported, run by ONNX Runtime inside the JVM, one row at a time. Sessions are thread-safe. */
abstract class OnnxModel implements AutoCloseable {

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;

    OnnxModel(byte[] onnx) throws OrtException {
        this.session = env.createSession(onnx, new OrtSession.SessionOptions());
    }

    /** Runs the graph on one row per named input and returns the first row of the named output. */
    float[] run(Map<String, float[]> inputs, String output) {
        var tensors = new LinkedHashMap<String, OnnxTensor>();
        try {
            for (var e : inputs.entrySet()) {
                tensors.put(e.getKey(), OnnxTensor.createTensor(env, new float[][] {e.getValue()}));
            }
            try (OrtSession.Result result = session.run(tensors)) {
                return ((float[][]) result.get(output).orElseThrow().getValue())[0];
            }
        } catch (OrtException e) {
            throw new IllegalStateException("ONNX Runtime failed", e);
        } finally {
            tensors.values().forEach(OnnxTensor::close);
        }
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }
}
