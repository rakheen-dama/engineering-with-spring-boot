package com.engineeringwithspringboot.consistenthashing.movement;

class RingMovementTest extends MovementContractTest {

    @Override
    String strategy() {
        return "ring";
    }
}
