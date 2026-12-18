package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Fact;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** What we did for an attempt, worked out from its row each time (contracts/README.md, "Facts"). */
@Component
public class AttemptFacts {

    private final Duration abandonedAfter;

    AttemptFacts(PaymentsProperties properties) {
        this.abandonedAfter = properties.abandonedAfter();
    }

    public List<Fact> of(Transaction tx) {
        var facts = new ArrayList<Fact>();
        var took = Duration.between(tx.createdAt(), tx.updatedAt());
        if ("network".equals(tx.resolvedBy())) {
            facts.add(fact("recorded-first", "attempt recorded before the network was asked; no database connection held for %,d ms",
                    took.toMillis()));
        }
        if (tx.cardErasedMs() != null) {
            facts.add(fact("card-erased", "card number erased from the vault %,d ms after the answer", tx.cardErasedMs()));
        }
        if (Transaction.NO_ANSWER.equals(tx.unknownReason())) {
            facts.add(tx.is(Transaction.UNKNOWN)
                    ? fact("no-answer", "no answer after %d s: the network may or may not have charged", took.toSeconds())
                    : fact("no-answer", "no answer came in time: the network might or might not have charged"));
        }
        if (Transaction.ABANDONED.equals(tx.unknownReason())) {
            facts.add(fact("abandoned", "found abandoned after %d s: the process that started this charge stopped",
                    abandonedAfter.toSeconds()));
        }
        if (tx.keyReplayedAt() != null) {
            facts.add(fact("idempotency-replayed", "answered from idempotency key: first used %d s ago",
                    Duration.between(tx.keyUsedAt(), tx.keyReplayedAt()).toSeconds()));
        }
        return facts;
    }

    private static Fact fact(String key, String text, Object... values) {
        return new Fact(key, String.format(Locale.ROOT, text, values));
    }
}
