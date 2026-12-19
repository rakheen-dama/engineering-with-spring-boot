package com.engineeringwithspringboot.newsfeed.systemtests.ep07b;

/** One flag, on the account, for all its followers. */
class FlagOnAccountTest extends BecomingACelebrityContract {

    @Override
    String flag() {
        return "on-account";
    }
}
