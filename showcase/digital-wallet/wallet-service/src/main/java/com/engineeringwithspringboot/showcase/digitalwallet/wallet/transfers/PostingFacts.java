package com.engineeringwithspringboot.showcase.digitalwallet.wallet.transfers;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Posted;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Posted.Entry;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Fact;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** What the ledger did for a request, in words (contracts/README.md, "Facts"). */
public final class PostingFacts {

    private PostingFacts() {
    }

    static List<Fact> of(Posted posted, Account payee) {
        if (posted.replayed()) {
            return List.of(replayed(posted, Instant.now()));
        }
        var entries = posted.entries();
        var facts = new ArrayList<Fact>();
        facts.add(new Fact("locked", "locked %d accounts in id order, waited %d ms; %d entries, sum %d; one transaction"
                .formatted(entries.stream().map(Entry::accountId).distinct().count(), posted.waited().toMillis(),
                        entries.size(), entries.stream().mapToLong(Entry::amount).sum())));
        if (payee.split()) {
            facts.add(new Fact("part", "credited to part %d of %d of %s's account: no queue on one row"
                    .formatted(entries.getLast().part(), payee.parts(), payee.name())));
        }
        return facts;
    }

    public static Fact replayed(Posted posted, Instant now) {
        return new Fact("replayed", "answered from key: first used " + ago(Duration.between(posted.movement().createdAt(), now))
                + " ago, nothing moved");
    }

    static String ago(Duration time) {
        if (time.toSeconds() < 1) {
            return "less than a second";
        }
        if (time.toMinutes() < 2) {
            return time.toSeconds() + " s";
        }
        return time.toHours() < 2 ? time.toMinutes() + " min" : time.toDays() < 2 ? time.toHours() + " h" : time.toDays() + " days";
    }
}
