package com.engineeringwithspringboot.strava.live;

/** Episode 8: which points a friend's poll gets, given the arrival it has seen already. */
interface Poll {

    /** Points with an arrival number above this are sent. */
    long after(long since);
}
