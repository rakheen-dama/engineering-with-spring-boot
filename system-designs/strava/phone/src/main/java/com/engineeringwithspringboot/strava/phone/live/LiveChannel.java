package com.engineeringwithspringboot.strava.phone.live;

/** Where live updates are sent from: a thread of their own in the app, the caller's in the contracts. */
public interface LiveChannel {

    void run(Runnable send);
}
