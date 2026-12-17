package com.engineeringwithspringboot.topk.systemtests.ep03;

/** A snapshot stays until a newer one replaces it, and says when it was computed ({@code asOf}). */
class ServeStaleTest extends CounterDownContract {

    @Override
    String onStale() {
        return "serve";
    }
}
