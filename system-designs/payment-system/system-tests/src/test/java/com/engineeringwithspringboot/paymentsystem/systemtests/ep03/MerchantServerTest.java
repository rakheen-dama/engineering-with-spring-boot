package com.engineeringwithspringboot.paymentsystem.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/**
 * ❌ The card is posted to the shop's server, which forwards it: the shop sees every card, and so does every hop after
 * it.
 */
@Tag("known-broken")
class MerchantServerTest extends CardDataContract {

    @Override
    protected String checkout() {
        return "merchant-server";
    }
}
