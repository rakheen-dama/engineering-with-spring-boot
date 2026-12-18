package com.engineeringwithspringboot.showcase.digitalwallet.wallet.transfers;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Accounts;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.activity.Activity;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.activity.EntryView;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.activity.MovementView;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.IdempotencyKey;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Ledger;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Posted;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Posting;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Fact;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused.Code;
import java.util.List;
import org.springframework.stereotype.Component;

/** One person pays another. */
@Component
public class Transfers {

    /** @param replayed paid before, at the movement's time; nothing moved now */
    public record Answer(MovementView movement, List<EntryView> entries, boolean replayed, List<Fact> facts) {
    }

    private final Accounts accounts;
    private final Ledger ledger;
    private final Activity activity;

    Transfers(Accounts accounts, Ledger ledger, Activity activity) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.activity = activity;
    }

    /** @param key the payer's own: nobody else's request, and none of the wallet's own postings, can have used it */
    public Answer pay(Account payer, String to, long amount, String note, String key) {
        var payee = accounts.withHandle(to)
                .orElseThrow(() -> new Refused(Code.PAYEE_UNKNOWN, "nobody here has this handle"));
        if (payee.id().equals(payer.id())) {
            throw new Refused(Code.PAYEE_IS_PAYER, "this is your own handle");
        }
        var posted = ledger.post(Posting.transfer(payer, payee, amount, note, new IdempotencyKey(payer.userId(), key)));
        return new Answer(MovementView.of(posted.movement(), payer, Person.of(payee)), entries(posted, payer, payee),
                posted.replayed(), PostingFacts.of(posted, payee));
    }

    private List<EntryView> entries(Posted posted, Account payer, Account payee) {
        if (posted.replayed()) {
            return activity.entries(List.of(posted.movement().id())).get(posted.movement().id());
        }
        return List.of(payer, payee).stream().map(account -> new EntryView(account.name(), posted.entries().stream()
                .filter(entry -> entry.accountId().equals(account.id())).mapToLong(Posted.Entry::amount).sum())).toList();
    }
}
