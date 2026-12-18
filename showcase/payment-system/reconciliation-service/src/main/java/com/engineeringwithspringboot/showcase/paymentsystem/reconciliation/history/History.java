package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.history;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.inquiry.Inquiries;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ledger.Books;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Fact;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** A payment's changes in the order they were committed, with what this service did about it. */
@Component
public class History {

    /** {@code lsn} is text: it may pass what a JavaScript number holds. */
    public record Item(String entity, String entityId, String op, String status, String lsn, Instant committedAt,
                       Instant recordedAt) {
    }

    public record View(List<Item> items, List<Fact> facts) {
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC);

    private final JdbcClient jdbc;
    private final Inquiries inquiries;
    private final Books books;

    History(JdbcClient jdbc, Inquiries inquiries, Books books) {
        this.jdbc = jdbc;
        this.inquiries = inquiries;
        this.books = books;
    }

    public View of(String merchantId, String paymentIntentId) {
        var items = jdbc.sql("""
                SELECT entity, entity_id, op, status, h.lsn::text AS lsn, committed_at, recorded_at FROM history h
                WHERE payment_intent_id = ? AND merchant_id = ? ORDER BY h.lsn, entity, entity_id""")
                .params(paymentIntentId, merchantId).query(Item.class).list();
        var facts = new ArrayList<Fact>();
        inquiries.ofPayment(merchantId, paymentIntentId).map(History::fact).ifPresent(facts::add);
        books.ofPayment(merchantId, paymentIntentId).stream().map(History::fact).forEach(facts::add);
        items.stream().max(Comparator.comparingLong(i -> Long.parseLong(i.lsn()))).ifPresent(newest -> {
            var lag = Math.max(0, Duration.between(newest.committedAt(), newest.recordedAt()).toMillis());
            facts.add(new Fact("history-lag", "history arrived %,d ms after the commit".formatted(lag)));
        });
        return new View(items, facts);
    }

    static Fact fact(Inquiries.Progress inquiry) {
        var tries = inquiry.attempt() + " of " + inquiry.maxAttempts();
        return switch (inquiry.state()) {
            case "open" -> new Fact("asking-network",
                    "no answer yet: asking the network at " + TIME.format(inquiry.nextAt()) + " (try " + tries + ")");
            case "gave_up" -> new Fact("asking-network",
                    "no answer after " + inquiry.attempt() + " tries: left for the settlement file");
            default -> new Fact("network-answered", switch (inquiry.result()) {
                case "not_received" -> "the network never received it, on try " + tries;
                case "already_settled" -> "the network's answer came after it was settled, on try " + tries;
                default -> "the network said " + inquiry.result() + ", on try " + tries;
            });
        };
    }

    static Fact fact(Books.Journal journal) {
        var legs = journal.entries().stream()
                .map(e -> money(e.amount()) + " " + e.account().replace('_', ' ')).collect(Collectors.joining(", "));
        long sum = journal.entries().stream().mapToLong(Books.Entry::amount).sum();
        return new Fact("journal-posted", "journal " + journal.id() + ": " + legs + ", sum " + sum);
    }

    private static String money(long amount) {
        return (amount < 0 ? "−" : "+") + BigDecimal.valueOf(Math.abs(amount), 2);
    }
}
