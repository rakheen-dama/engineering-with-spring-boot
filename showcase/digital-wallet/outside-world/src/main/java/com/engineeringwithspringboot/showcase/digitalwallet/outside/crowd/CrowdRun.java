package com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd;

import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** One run of the crowd, as it is now (contracts/openapi/demo-api.yaml). */
record CrowdRun(String id, Kind kind, State state, String shop, List<String> people, Instant startedAt,
                Instant firstPaymentAt, Instant endedAt, String error, Told told, Ledger ledger) {

    enum Kind {
        LUNCH_RUSH, BACK_AND_FORTH;

        @JsonValue
        String text() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    enum State {
        PREPARING, PAYING, FINISHING, DONE, FAILED;

        @JsonValue
        String text() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** What the customers were told: {@code payments = paid + refused + failed + waiting + givenUp}. */
    record Told(int payments, int paid, long paidAmount, int repeated, int refused, int failed, int waiting,
                int givenUp, int retries) {
    }

    /** What the wallet says moved. Null before the first payment, and when it couldn't be read as the run ended. */
    record Ledger(long received, boolean agrees) {

        static Ledger of(Kind kind, long received, long paidAmount) {
            return new Ledger(received, received == (kind == Kind.LUNCH_RUSH ? paidAmount : 0));
        }
    }
}
