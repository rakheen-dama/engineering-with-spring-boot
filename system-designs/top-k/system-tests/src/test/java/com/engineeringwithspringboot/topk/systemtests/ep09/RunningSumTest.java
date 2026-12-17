package com.engineeringwithspringboot.topk.systemtests.ep09;

/**
 * A running count per video: a refresh adds the minute that enters and subtracts the one that leaves (two minutes
 * of rows), and the top 5 is an index read.
 */
class RunningSumTest extends RollingHourContract {

    @Override
    String rollingHour() {
        return "running";
    }
}
