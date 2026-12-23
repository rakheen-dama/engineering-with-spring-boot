package com.engineeringwithspringboot.realtimeupdates.ownership;

/** Episode 7: consistent hashing; one owner per room, and only the rooms that change owner are cut. */
class RingOwnershipTest extends OwnershipContractTest {

    @Override
    protected String fanout() {
        return "ring";
    }
}
