package com.engineeringwithspringboot.topk.ingest;

/** Test seam (episode 11): runs after each view of a request has been handed to the producer. */
public interface SendHooks {

    /** {@code index}: the view's position in its request, from 0. Throwing fails the request there. */
    void afterSend(int index);
}
