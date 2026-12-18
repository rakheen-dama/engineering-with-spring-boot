package com.engineeringwithspringboot.showcase.digitalwallet.notification.inbox;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.movements.Movement;
import java.time.Duration;

/** What people are told (contracts/events.md). */
final class Wording {

    private Wording() {
    }

    static String of(Movement movement) {
        var amount = "%d.%02d".formatted(movement.amount() / 100, movement.amount() % 100);
        var text = switch (movement.kind()) {
            case transfer -> movement.payerName() + " paid you " + amount;
            case top_up -> "Your top-up of " + amount + " has arrived";
            case cash_out_hold -> amount + " is on hold for your cash-out";
            case cash_out_paid -> "Your cash-out of " + amount + " has been paid to your bank";
            case cash_out_given_back ->
                    "Your cash-out of " + amount + " didn't go through; the money is back in your wallet";
            case cash_out_returned -> "Your bank sent back " + amount + "; the money is back in your wallet";
        };
        return movement.note() == null || movement.note().isBlank() ? text : text + " · \"" + movement.note() + "\"";
    }

    /** "240 ms", "2.4 s", "3 min", "5 h": how long the news took. */
    static String took(Duration time) {
        long millis = Math.max(0, time.toMillis());       // two clocks may disagree a little
        if (millis < 1000) {
            return millis + " ms";
        }
        if (millis < 60_000) {
            return "%d.%d s".formatted(millis / 1000, millis % 1000 / 100);
        }
        return time.toMinutes() < 120 ? time.toMinutes() + " min" : time.toHours() + " h";
    }
}
