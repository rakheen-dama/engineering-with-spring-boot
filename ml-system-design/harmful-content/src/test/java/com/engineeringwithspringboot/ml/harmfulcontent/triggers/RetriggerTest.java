package com.engineeringwithspringboot.ml.harmfulcontent.triggers;

class RetriggerTest extends TriggerContract {

    @Override
    String trigger() {
        return "retrigger";
    }

    @Override
    String pythonRun() {
        return "retrigger";
    }
}
