package com.engineeringwithspringboot.ml.harmfulcontent.store;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;

/** float32 vectors in Redis: little-endian bytes, Base64. Exact, and the same bytes for the same content. */
public final class Floats {

    private Floats() {
    }

    public static byte[] bytes(float[]... vectors) {
        int n = 0;
        for (float[] v : vectors) n += v.length;
        ByteBuffer buffer = ByteBuffer.allocate(4 * n).order(ByteOrder.LITTLE_ENDIAN);
        for (float[] v : vectors) for (float f : v) buffer.putFloat(f);
        return buffer.array();
    }

    public static String encode(float[] vector) {
        return Base64.getEncoder().encodeToString(bytes(vector));
    }

    public static float[] decode(String encoded) {
        ByteBuffer buffer = ByteBuffer.wrap(Base64.getDecoder().decode(encoded)).order(ByteOrder.LITTLE_ENDIAN);
        float[] out = new float[buffer.remaining() / 4];
        for (int i = 0; i < out.length; i++) out[i] = buffer.getFloat();
        return out;
    }
}
