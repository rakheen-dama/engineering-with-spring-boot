package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.CardNetwork;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ledger.Ledger;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Locale;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Stores the lines of the network's files, each with its journal: the network has paid, whatever we think of it. */
@Component
class Lines {

    private final JdbcClient jdbc;
    private final Ledger ledger;

    Lines(JdbcClient jdbc, Ledger ledger) {
        this.jdbc = jdbc;
        this.ledger = ledger;
    }

    /** A line that comes again replaces what its file said before; the ledger keeps the amount it was first paid with. */
    @Transactional
    void store(LocalDate date, CardNetwork.Line line) {
        var currency = line.currency().toLowerCase(Locale.ROOT);
        jdbc.sql("""
                INSERT INTO settlement_lines (settlement_date, reference, order_id, merchant_id, amount, currency, auth_code,
                                              approved_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (settlement_date, reference) DO UPDATE SET amount = excluded.amount,
                    currency = excluded.currency, auth_code = excluded.auth_code, approved_at = excluded.approved_at""")
                .params(date, line.reference(), line.order(), line.merchant(), line.amount(), currency, line.authCode(),
                        line.at() == null ? null : Timestamp.from(line.at())).update();
        ledger.settled(line.reference(), line.merchant(), line.amount(), currency);
    }
}
