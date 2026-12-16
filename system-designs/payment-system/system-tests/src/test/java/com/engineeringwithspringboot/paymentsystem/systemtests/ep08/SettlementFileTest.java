package com.engineeringwithspringboot.paymentsystem.systemtests.ep08;

/** The day's settlement file is matched line by line against every transaction of that day, whatever its state. */
class SettlementFileTest extends SettlementContract {

    @Override
    protected String option() {
        return "settlement-file";
    }
}
