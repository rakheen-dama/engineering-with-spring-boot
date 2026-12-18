package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Balances.Locked;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Posted.Entry;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.outbox.MovementEvent;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.outbox.Outbox;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused.Code;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves money. One movement is one database transaction: its key is claimed, the rows are locked, the payer's money is
 * checked, entries and balances are written, and so is the event that tells its owner. All of it happens or none, so a
 * request that got no answer can be sent again with its key.
 * <p>
 * It runs at read committed: a request that waited for a lock then sees what the one before it left, and goes on from
 * there. (At repeatable read Postgres would turn it away.)
 */
@Component
public class Ledger {

    private final Movements movements;
    private final Balances balances;
    private final Outbox outbox;
    private final TransactionTemplate transaction;

    Ledger(Movements movements, Balances balances, Outbox outbox, PlatformTransactionManager transactions) {
        this.movements = movements;
        this.balances = balances;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** @throws Refused when the payer hasn't got it, the key was another request's, or the database's walls say no */
    public Posted post(Posting posting) {
        try {
            return transaction.execute(status -> move(posting));
        } catch (DataIntegrityViolationException e) {
            throw Walls.refusal(e, posting);
        }
    }

    /** What has been posted for a top-up or cash-out, in order. */
    public List<Movement> recorded(String reference) {
        return movements.of(reference);
    }

    private Posted move(Posting posting) {
        var claimed = movements.claim(Ids.next("mv_"), posting);
        if (claimed.isEmpty()) {
            return again(posting);
        }
        var spending = !posting.from().walletsOwn();
        var from = spending ? balances.all(posting.from()) : List.of(balances.next(posting.from()));
        var to = balances.next(posting.to());
        var wanted = new ArrayList<>(from);
        wanted.add(to);

        var started = System.nanoTime();
        var locked = balances.lock(wanted);
        var waited = Duration.ofNanos(System.nanoTime() - started);

        var entries = new ArrayList<Entry>();
        if (spending) {
            entries.addAll(spend(locked.stream().filter(row -> row.accountId().equals(posting.from().id())).toList(),
                    posting.amount()));
        } else {
            entries.add(new Entry(posting.from().id(), from.getFirst().part(), -posting.amount()));
        }
        entries.add(new Entry(posting.to().id(), to.part(), posting.amount()));

        balances.apply(claimed.get().id(), entries);
        outbox.add(event(claimed.get(), posting));
        return new Posted(claimed.get(), false, List.copyOf(entries), waited);
    }

    /**
     * Somebody was first. Under this key: the same request gets the movement it made, another one is refused. Under another
     * key: this step, or the cash-out's other outcome, has been taken.
     */
    private Posted again(Posting posting) {
        var earlier = movements.withKey(posting.key()).orElseThrow(() -> Walls.recorded(posting));
        if (!earlier.requestHash().equals(posting.hash())) {
            throw new Refused(Code.IDEMPOTENCY_KEY_REUSED, "this key was used for another request");
        }
        return new Posted(earlier.movement(), true, List.of(), Duration.ZERO);
    }

    /** Takes the amount from the payer's parts, one after the other, until it is covered. */
    private static List<Entry> spend(List<Locked> rows, long amount) {
        var has = rows.stream().mapToLong(Locked::amount).sum();
        if (has < amount) {
            throw new Refused(Code.INSUFFICIENT_FUNDS, "You have " + cents(has)).with("balance", has);
        }
        var entries = new ArrayList<Entry>();
        var left = amount;
        for (var row : rows) {
            var taken = Math.min(row.amount(), left);
            if (taken > 0) {
                entries.add(new Entry(row.accountId(), row.part(), -taken));
                left -= taken;
            }
        }
        return entries;
    }

    private static MovementEvent event(Movement movement, Posting posting) {
        var payer = posting.kind() == Kind.TRANSFER
                ? new MovementEvent.Party(posting.from().handle(), posting.from().name()) : null;
        return new MovementEvent(movement.id(), movement.kind().key(), posting.owner().userId(), movement.amount(), payer,
                movement.note(), movement.reference(), movement.createdAt());
    }

    private static String cents(long amount) {
        return "%d.%02d".formatted(amount / 100, amount % 100);
    }
}
