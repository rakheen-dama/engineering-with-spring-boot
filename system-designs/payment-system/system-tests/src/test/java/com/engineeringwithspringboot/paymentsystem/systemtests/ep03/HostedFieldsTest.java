package com.engineeringwithspringboot.paymentsystem.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/**
 * ❌ for {@code nothingBeforeTheVaultSeesTheCardNumber} only. The iframe keeps the card from the shop, but the number
 * reaches the gateway in plain text (TLS ends before it), and anything there that logs bodies has it.
 */
@Tag("known-broken")
class HostedFieldsTest extends CardDataContract {

    @Override
    protected String checkout() {
        return "hosted-fields";
    }
}
