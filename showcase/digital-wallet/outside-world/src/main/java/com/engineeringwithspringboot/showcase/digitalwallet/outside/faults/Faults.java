package com.engineeringwithspringboot.showcase.digitalwallet.outside.faults;

import java.util.Locale;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What goes wrong in the outside world, kept in the database with everything else it knows. */
@Component
public class Faults {

    /** @param lostEvents waiting to be sent after all */
    public record State(boolean quiet, boolean loseNextEvent, boolean repeatNextEvent, boolean failNextPayout,
                        boolean overchargeNextCard, long lostEvents) {
    }

    /** What to change; null leaves it as it is. */
    public record Change(Boolean quiet, Boolean loseNextEvent, Boolean repeatNextEvent, Boolean failNextPayout,
                         Boolean overchargeNextCard) {
    }

    /** Faults that happen once and are off again. */
    public enum Once { LOSE_NEXT_EVENT, REPEAT_NEXT_EVENT, FAIL_NEXT_PAYOUT, OVERCHARGE_NEXT_CARD }

    private final JdbcClient db;

    Faults(JdbcClient db) {
        this.db = db;
    }

    public State now() {
        return db.sql("SELECT faults.*, (SELECT count(*) FROM events WHERE state = 'lost') AS lost_events FROM faults")
                .query(State.class).single();
    }

    public State set(Change change) {
        db.sql("""
                UPDATE faults SET quiet = coalesce(:quiet::boolean, quiet),
                    lose_next_event = coalesce(:lose::boolean, lose_next_event),
                    repeat_next_event = coalesce(:repeat::boolean, repeat_next_event),
                    fail_next_payout = coalesce(:fail::boolean, fail_next_payout),
                    overcharge_next_card = coalesce(:overcharge::boolean, overcharge_next_card)""")
                .param("quiet", change.quiet()).param("lose", change.loseNextEvent())
                .param("repeat", change.repeatNextEvent()).param("fail", change.failNextPayout())
                .param("overcharge", change.overchargeNextCard()).update();
        return now();
    }

    public boolean quiet() {
        return db.sql("SELECT quiet FROM faults").query(Boolean.class).single();
    }

    /** True when it was on. It is off from then on, if the transaction this is part of goes through. */
    public boolean take(Once fault) {
        var column = fault.name().toLowerCase(Locale.ROOT);
        return db.sql("UPDATE faults SET " + column + " = false WHERE " + column).update() == 1;
    }
}
