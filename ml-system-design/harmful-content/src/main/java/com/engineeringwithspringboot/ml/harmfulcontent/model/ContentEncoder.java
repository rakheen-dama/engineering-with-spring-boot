package com.engineeringwithspringboot.ml.harmfulcontent.model;

import ai.onnxruntime.OrtException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

/**
 * The heavy model's content towers (encoder.onnx): text and image vectors in, the content embedding out. In a
 * real system this is the expensive part (a vision transformer and a text encoder); it reads only the content, so its
 * output can be cached by content hash (episode 11b). Counts its runs in {@link ModelCalls}.
 */
public final class ContentEncoder extends OnnxModel {

    private final ModelCalls calls;
    private final String version;

    public ContentEncoder(byte[] onnx, ModelCalls calls) throws OrtException {
        super(onnx);
        this.calls = calls;
        this.version = sha256(onnx).substring(0, 16);
    }

    /** Identifies these weights: an embedding from another encoder is a different vector for the same content. */
    public String version() {
        return version;
    }

    /** Hex SHA-256 of some bytes (the encoder's weights, a post's content). */
    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public float[] encode(float[] text, float[] image) {
        calls.encoder();
        return run(Map.of("text", text, "image", image), "embedding");
    }
}
