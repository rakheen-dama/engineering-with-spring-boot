package com.engineeringwithspringboot.ml.harmfulcontent.cache;

import org.junit.jupiter.api.Tag;

/** ❌ The encoder runs every time the heavy model does. */
@Tag("known-broken")
class NoCacheTest extends EncoderContract {

    @Override
    String embeddings() {
        return "no-cache";
    }
}
