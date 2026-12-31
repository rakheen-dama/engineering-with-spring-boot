package com.engineeringwithspringboot.showcase.uber.city.phone;

import com.engineeringwithspringboot.showcase.uber.city.map.Place;

/**
 * When a driver's phone has to say where it is (contracts/phone.md, "Pings"; contracts/vectors/pings.json). It looks once a second
 * and pings when its last word is about to be 100 m off, or 20 s old: location-service forgets a driver after 30. A ping that
 * wasn't taken counts for nothing: the next one follows 2 s after it, and so on until one is. Times are the phone's own, in
 * milliseconds.
 */
final class Pings {

    private static final int METRES = 100;
    private static final int HEARTBEAT = 20_000;
    private static final int AGAIN = 2_000;

    private Place heard;
    private long heardAt;
    private long lostAt = -AGAIN;
    private boolean lost = true;                                    // nobody has heard anything yet

    /** @param step how far the driver has moved since the look before, and may move until the next */
    boolean due(long now, Place here, double step) {
        return lost ? now - lostAt >= AGAIN : heard.metresTo(here) + step > METRES || now - heardAt >= HEARTBEAT;
    }

    /** @param taken whether Kerbline said so */
    void sent(long now, Place here, boolean taken) {
        lost = !taken;
        if (taken) {
            heard = here;
            heardAt = now;
        } else {
            lostAt = now;
        }
    }
}
