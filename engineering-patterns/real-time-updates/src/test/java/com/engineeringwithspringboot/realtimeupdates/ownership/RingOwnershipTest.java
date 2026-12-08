package com.engineeringwithspringboot.realtimeupdates.ownership;

/** Episode 7: consistent hashing; one owner per room, and 3 -> 4 instances moves about a quarter of them. */
class RingOwnershipTest extends OwnershipContractTest {

    @Override
    protected String fanout() {
        return "ring";
    }
}
