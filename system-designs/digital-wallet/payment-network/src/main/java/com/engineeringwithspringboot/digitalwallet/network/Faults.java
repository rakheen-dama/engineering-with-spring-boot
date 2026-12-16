package com.engineeringwithspringboot.digitalwallet.network;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * What the outside world does wrong, switched on per count through the admin API: each counter is how many of the
 * next charges, payouts or events it applies to.
 */
@Component
public class Faults {

    /** A charge is accepted ("processing"), then declined: the card's bank said no after all (episode 7). */
    final AtomicInteger declineAfterAccept = new AtomicInteger();
    /** The request is carried out, but its reply arrives after the caller has given up (episodes 7b and 9). */
    final AtomicInteger lostReplies = new AtomicInteger();
    /** A payout fails (episode 9). */
    final AtomicInteger failPayouts = new AtomicInteger();
    /** An event is delivered twice, same event id (episode 8). */
    final AtomicInteger duplicateEvents = new AtomicInteger();
    /** The same change is sent as two events with different ids, which Stripe says can happen (episode 8). */
    final AtomicInteger duplicateAsNewEvent = new AtomicInteger();
    /** An event is never delivered (episode 8b). */
    final AtomicInteger dropEvents = new AtomicInteger();
    /** An event is held back until {@code /admin/webhooks/release} (episode 8b's late webhook). */
    final AtomicInteger holdEvents = new AtomicInteger();

    static boolean take(AtomicInteger counter) {
        return counter.getAndUpdate(n -> Math.max(0, n - 1)) > 0;
    }
}
