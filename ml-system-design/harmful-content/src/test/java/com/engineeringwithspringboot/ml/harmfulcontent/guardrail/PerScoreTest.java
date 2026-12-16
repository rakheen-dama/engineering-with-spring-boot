package com.engineeringwithspringboot.ml.harmfulcontent.guardrail;

import org.junit.jupiter.api.Tag;

/** ❌ The upload-time threshold, kept when re-scoring was switched on: each re-score is another chance to cross it. */
@Tag("known-broken")
class PerScoreTest extends GuardrailContract {

    @Override
    String threshold() {
        return "per-score";
    }

    @Override
    String pythonRun() {
        return "retrigger";
    }
}
