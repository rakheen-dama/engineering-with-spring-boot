package com.engineeringwithspringboot.webhooks.systemtests.ep09;

/** ✅ Old and new secrets both sign for a while; the receiver switches when it is ready. */
class OverlapRotationTest extends RotationContract {

    @Override
    protected String rotation() {
        return "overlap";
    }
}
