package com.engineeringwithspringboot.consistenthashing.movement;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ModuloMovementTest extends MovementContractTest {

    @Override
    String strategy() {
        return "modulo";
    }
}
