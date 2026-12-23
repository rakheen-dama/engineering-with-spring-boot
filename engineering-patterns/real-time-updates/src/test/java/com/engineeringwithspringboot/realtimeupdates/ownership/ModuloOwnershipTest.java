package com.engineeringwithspringboot.realtimeupdates.ownership;

/**
 * Episode 7: hash mod N also gives each room one owner, and moving loses nothing, so it passes here.
 * What it gets wrong is how many rooms move: {@link ModuloPlacementTest}.
 */
class ModuloOwnershipTest extends OwnershipContractTest {

    @Override
    protected String fanout() {
        return "modulo";
    }
}
