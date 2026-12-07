package com.engineeringwithspringboot.scalingwrites.live;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

final class Send {

    /** Waits for Kafka's acknowledgement. */
    static void await(CompletableFuture<?> sent) {
        try {
            sent.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Kafka did not take the message", e.getCause());
        }
    }

    private Send() {
    }
}
