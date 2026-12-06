package com.engineeringwithspringboot.multistep.compensation;

/** Episode 6: compensation is just more workers reacting to failure events. */
class ChoreographyCompensationTest extends CompensationContractTest {

    @Override
    protected String strategy() {
        return "choreography";
    }
}
