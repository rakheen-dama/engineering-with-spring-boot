package com.engineeringwithspringboot.apidesign.errors;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class AdHocErrorsTest extends ErrorContractTest {

    @Override
    protected String style() {
        return "ad-hoc";
    }
}
