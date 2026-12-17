package com.engineeringwithspringboot.topk.reads;

/** Episode 2: how a read is answered. */
interface Reads {

    TopK read(Window window, int k);

    /** No answer to give: counter-service unreachable or too slow, or no snapshot of the window yet. */
    final class Unavailable extends RuntimeException {
        Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
