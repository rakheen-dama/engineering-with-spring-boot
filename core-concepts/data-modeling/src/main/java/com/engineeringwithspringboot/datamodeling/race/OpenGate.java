package com.engineeringwithspringboot.datamodeling.race;

import org.springframework.stereotype.Component;

/** The app's gate: never holds anything. */
@Component
class OpenGate implements WriteGate {

    @Override
    public void beforeWrite(String operation) {
    }
}
