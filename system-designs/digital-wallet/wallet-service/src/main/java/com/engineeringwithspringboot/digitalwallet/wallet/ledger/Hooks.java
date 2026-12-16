package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Calls the test seams that are present (none in the running service). */
@Component
public class Hooks {

    private final ObjectProvider<WalletHooks> hooks;

    Hooks(ObjectProvider<WalletHooks> hooks) {
        this.hooks = hooks;
    }

    public void at(WalletHooks.Point point, UUID transactionId) {
        hooks.orderedStream().forEach(h -> h.at(point, transactionId));
    }
}
