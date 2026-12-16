package com.engineeringwithspringboot.digitalwallet.funding;

import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Calls the test seams that are present (none in the running service). */
@Component
public class Hooks {

    private final ObjectProvider<FundingHooks> hooks;

    Hooks(ObjectProvider<FundingHooks> hooks) {
        this.hooks = hooks;
    }

    public void at(FundingHooks.Point point, UUID id) {
        hooks.orderedStream().forEach(h -> h.at(point, id));
    }
}
