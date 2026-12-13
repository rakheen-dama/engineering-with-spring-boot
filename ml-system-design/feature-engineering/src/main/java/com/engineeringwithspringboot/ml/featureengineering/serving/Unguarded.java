package com.engineeringwithspringboot.ml.featureengineering.serving;

import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
import org.springframework.stereotype.Component;

/** Episode 8, the ❌: every input goes to the model as it arrives, whatever upstream changed. */
@Component("unguarded")
public class Unguarded implements DriftGuard {

    @Override
    public RawInputs check(RawInputs inputs) {
        return inputs;
    }

    @Override
    public void reset() {}
}
