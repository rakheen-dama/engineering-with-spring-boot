package com.engineeringwithspringboot.ml.harmfulcontent.guardrail;

class SequenceTest extends GuardrailContract {

    @Override
    String threshold() {
        return "sequence";
    }

    @Override
    String pythonRun() {
        return "sequence";
    }
}
