package com.engineeringwithspringboot.temporal.dispatch;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DispatcherSingletonTest extends DispatchContractTest {

    @Override
    String strategy() {
        return "dispatcher-singleton";
    }
}
