package com.engineeringwithspringboot.uber.systemtests.ep09;

/** There is a minute: look again, and further. */
class KeepLookingTest extends NobodyYetContract {

    @Override
    String onEmpty() {
        return "keep-looking";
    }
}
