package com.engineeringwithspringboot.showcase.digitalwallet.funding.books;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.books.NetworkCheck.Difference;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.books.NetworkCheck.OnHold;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.books.NetworkCheck.Sides;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.books.NetworkCheck.Why;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.NetworkClient;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.NetworkClient.What;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.NoAnswer;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.WalletClient;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused.Code;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Lays three records side by side: every charge and payout of the network, every top-up and cash-out of ours, and the
 * ledger's totals (contracts/README.md, "The books").
 */
@Component
class Comparison {

    private static final Set<String> OPEN = Set.of("pending", "requested", "on_hold", "sent", "unconfirmed");
    private static final Set<String> MONEY_ON_HOLD = Set.of("on_hold", "sent", "unconfirmed", "needs_person");

    /** A charge or payout at the network: how much of it was really moved, and what it says about it. */
    private record Theirs(long moved, String status) {

        Theirs and(Theirs other) {
            return new Theirs(moved + other.moved, status + ", " + other.status);
        }
    }

    private record Ours(String kind, String id, long amount, String status, boolean held, Instant createdAt) {

        boolean is(String status) {
            return this.status.equals(status);
        }

        long booked() {
            return is("credited") || is("paid") ? amount : 0;
        }
    }

    private final JdbcClient jdbc;
    private final NetworkClient network;
    private final WalletClient wallet;
    private final int pageSize;

    Comparison(JdbcClient jdbc, NetworkClient network, WalletClient wallet, FundingProperties properties) {
        this.jdbc = jdbc;
        this.network = network;
        this.wallet = wallet;
        this.pageSize = properties.books().page();
    }

    Reading read(Instant deadline) {
        var charged = all(What.CHARGE, "succeeded", deadline);
        var paidOut = all(What.PAYOUT, "paid", deadline);
        long chargedThere = sum(charged);
        long paidThere = sum(paidOut);
        var ours = jdbc.sql("""
                SELECT 'top_up' AS kind, id, amount, status, false AS held, created_at FROM top_ups
                UNION ALL SELECT 'cash_out', id, amount, status,
                    EXISTS (SELECT 1 FROM steps WHERE reference = cash_outs.id AND step = 'on_hold'), created_at
                FROM cash_outs ORDER BY created_at, id""")
                .query(Comparison::ours).list();

        long credited = 0;
        long paid = 0;
        long onHold = 0;
        var differences = new ArrayList<Difference>();
        var said = new HashMap<String, String>();
        for (var one : ours) {
            boolean topUp = one.kind().equals("top_up");
            credited += topUp ? one.booked() : 0;
            paid += topUp ? 0 : one.booked();
            onHold += one.held() && MONEY_ON_HOLD.contains(one.status()) ? one.amount() : 0;
            var there = (topUp ? charged : paidOut).remove(one.id());
            long amountThere = there == null ? 0 : there.moved();
            if (amountThere != one.booked() || one.is("needs_person")) {
                differences.add(new Difference(one.kind(), one.id(), amountThere, one.amount(), one.booked(), why(one),
                        one.createdAt()));
                said.put(one.id(), there == null ? "nothing" : there.moved() + " " + there.status());
            }
        }
        strangers("top_up", charged, differences);
        strangers("cash_out", paidOut, differences);
        var ledger = totals();
        return new Reading(new Sides(chargedThere, credited), new Sides(paidThere, paid),
                new OnHold(ledger.onHold(), onHold), differences, said,
                new Reading.LedgerOff(Math.abs(ledger.toppedUp() - credited), Math.abs(ledger.paidOut() - paid)));
    }

    private static Why why(Ours one) {
        return one.is("needs_person") ? Why.needs_person : OPEN.contains(one.status()) ? Why.in_progress : Why.unexplained;
    }

    /** What is left of the network's is about nothing of ours. */
    private static void strangers(String kind, Map<String, Theirs> left, List<Difference> differences) {
        left.forEach((reference, there) -> {
            if (there.moved() != 0) {
                differences.add(new Difference(kind, reference, there.moved(), 0, 0, Why.unexplained, null));
            }
        });
    }

    /** Everything the network has, by our reference. */
    private Map<String, Theirs> all(What what, String done, Instant deadline) {
        var all = new HashMap<String, Theirs>();
        String after = null;
        do {
            if (Instant.now().isAfter(deadline)) {
                throw new Refused(Code.NETWORK_UNAVAILABLE, "reading the network's records takes too long");
            }
            NetworkClient.Transfers page;
            try {
                page = network.all(what, after, pageSize);
            } catch (NoAnswer e) {
                throw new Refused(Code.NETWORK_UNAVAILABLE, "the payment network isn't answering");
            }
            page.items().forEach(transfer -> all.merge(transfer.reference(), new Theirs(
                    transfer.status().equals(done) ? transfer.amount() : 0, transfer.status()), Theirs::and));
            after = page.next();
        } while (after != null);
        return all;
    }

    private WalletClient.Totals totals() {
        try {
            return wallet.totals();
        } catch (NoAnswer e) {
            throw new Refused(Code.WALLET_UNAVAILABLE, "the wallet isn't answering");
        }
    }

    /** Who waits for a person, as it is now. What the network moved is known from when it was asked. */
    List<Difference> needsPerson() {
        return jdbc.sql("""
                SELECT 'top_up' AS kind, id, coalesce(network_amount, 0) AS there, amount, created_at
                FROM top_ups WHERE status = 'needs_person'
                UNION ALL SELECT 'cash_out', id, coalesce(network_amount, 0), amount, created_at
                FROM cash_outs WHERE status = 'needs_person' ORDER BY created_at, id""")
                .query((row, n) -> new Difference(row.getString("kind"), row.getString("id"), row.getLong("there"),
                        row.getLong("amount"), 0, Why.needs_person, createdAt(row))).list();
    }

    private static Ours ours(ResultSet row, int n) throws SQLException {
        return new Ours(row.getString("kind"), row.getString("id"), row.getLong("amount"), row.getString("status"),
                row.getBoolean("held"), createdAt(row));
    }

    private static Instant createdAt(ResultSet row) throws SQLException {
        return row.getObject("created_at", OffsetDateTime.class).toInstant();
    }

    private static long sum(Map<String, Theirs> all) {
        return all.values().stream().mapToLong(Theirs::moved).sum();
    }
}
