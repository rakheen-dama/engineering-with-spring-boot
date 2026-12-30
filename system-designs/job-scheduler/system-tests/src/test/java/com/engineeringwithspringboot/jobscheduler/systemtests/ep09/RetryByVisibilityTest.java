package com.engineeringwithspringboot.jobscheduler.systemtests.ep09;

/** The same message, hidden for longer each time, until SQS puts it aside. */
class RetryByVisibilityTest extends RetryContract {

    @Override
    String retry() {
        return "visibility";
    }
}
