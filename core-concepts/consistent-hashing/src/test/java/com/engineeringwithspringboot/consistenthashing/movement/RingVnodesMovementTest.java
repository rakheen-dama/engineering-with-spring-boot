package com.engineeringwithspringboot.consistenthashing.movement;

class RingVnodesMovementTest extends MovementContractTest {

    @Override
    String strategy() {
        return "ring-vnodes";
    }
}
