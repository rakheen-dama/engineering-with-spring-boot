package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.methods.PaymentMethod;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Cursor;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Page;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.TraceContexts;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The tables {@code top_ups} and {@code cash_outs}, with their steps. Times are Postgres's. */
@Component
public class Requests {

    /**
     * One round of finding out, ours to do.
     *
     * @param byEvent an event asked for it, not the clock
     * @param tooOld  asked for so long ago that the network may have dropped our key: never send it again
     * @param silent  the network hasn't known of it for that long either: without an answer now, a person should look
     */
    public record Claim(MoneyRequest request, boolean byEvent, boolean tooOld, boolean silent) {

        public LearnedBy learnedBy() {
            return byEvent ? LearnedBy.EVENT : LearnedBy.LOOKUP;
        }
    }

    private static final String COLUMNS = """
            r.id, r.user_id, r.account_id, r.amount, r.status, r.no_outcome, r.learned_by, r.reason_code, r.network_amount, r.questions,
            r.next_check_at, r.traceparent, r.created_at,
            m.id AS method_id, m.network_id AS method_network_id, m.kind AS method_kind, m.brand, m.last4,
            m.created_at AS method_created_at""";

    private static final List<String> OPEN = Arrays.stream(Status.values()).filter(Status::open).map(Status::key).toList();

    private final JdbcClient jdbc;
    private final FundingProperties.Settle settle;
    private final TraceContexts traces;

    Requests(JdbcClient jdbc, FundingProperties properties, TraceContexts traces) {
        this.jdbc = jdbc;
        this.settle = properties.settle();
        this.traces = traces;
    }

    /** The first check comes after any live request has ended. Empty: a copy of this request was faster. */
    @Transactional
    public Optional<String> add(Kind kind, String userId, String key, String accountId, PaymentMethod method, long amount) {
        var id = Ids.next(kind.prefix());
        int added = jdbc.sql("INSERT INTO " + kind.table() + """
                 (id, user_id, account_id, idempotency_key, payment_method_id, amount, traceparent, next_check_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, now() + make_interval(secs => ?))
                ON CONFLICT (user_id, idempotency_key) DO NOTHING""")
                .params(id, userId, accountId, key, method.id(), amount, traces.current(), seconds(settle.firstCheck()))
                .update();
        if (added == 0) {
            return Optional.empty();
        }
        step(id, "requested");
        return Optional.of(id);
    }

    public MoneyRequest get(Kind kind, String id) {
        return read(kind, "WHERE r.id = ?", id).single();
    }

    public Optional<MoneyRequest> find(Kind kind, String userId, String id) {
        return read(kind, "WHERE r.id = ? AND r.user_id = ?", id, userId).optional();
    }

    public Optional<MoneyRequest> byKey(Kind kind, String userId, String key) {
        return read(kind, "WHERE r.user_id = ? AND r.idempotency_key = ?", userId, key).optional();
    }

    private JdbcClient.MappedQuerySpec<MoneyRequest> read(Kind kind, String where, Object... parameters) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM " + kind.table()
                        + " r JOIN payment_methods m ON m.id = r.payment_method_id " + where)
                .params(parameters).query((row, n) -> request(kind, row));
    }

    /** One person's, newest first. */
    public Page<MoneyRequest> page(Kind kind, String userId, String cursor, int limit) {
        var from = Cursor.read(kind.table(), cursor);
        var rows = from == null
                ? read(kind, "WHERE r.user_id = ? ORDER BY r.created_at DESC, r.id DESC LIMIT ?", userId, limit + 1).list()
                : read(kind, """
                        WHERE r.user_id = ? AND (r.created_at, r.id) < (?, ?)
                        ORDER BY r.created_at DESC, r.id DESC LIMIT ?""",
                        userId, from.at().atOffset(ZoneOffset.UTC), from.id(), limit + 1).list();
        return Page.of(rows, limit, last -> Cursor.of(kind.table(), last.createdAt(), last.id()));
    }

    /** The steps of each of these, oldest first. */
    public Map<String, List<Step>> steps(List<String> references) {
        var steps = new HashMap<String, List<Step>>();
        if (!references.isEmpty()) {
            jdbc.sql("SELECT reference, step, at, movement_id FROM steps WHERE reference IN (:references) ORDER BY n")
                    .param("references", references)
                    .query((row, n) -> steps.computeIfAbsent(row.getString("reference"), r -> new ArrayList<>())
                            .add(new Step(row.getString("step"), instant(row, "at"), row.getString("movement_id")))).list();
        }
        return steps;
    }

    // ── the worker's side ──

    /**
     * Takes rows whose time has come, skipping those that somebody else is taking, and puts the next check off: 5 s, 10 s,
     * 20 s ... Committed before anything is asked, so an event during the round brings the row back at once, and a
     * process that dies brings it back later. A hold waits at least as long as a live request or a round may take: the
     * wallet could refuse one try and allow the next, so two must not be under way at once.
     */
    public List<Claim> claim(Kind kind, int limit) {
        return jdbc.sql("""
                WITH due AS (
                    SELECT id, woken FROM %s WHERE next_check_at <= now()
                    ORDER BY next_check_at LIMIT :limit FOR UPDATE SKIP LOCKED)
                UPDATE %s r SET questions = r.questions + 1, woken = false,
                    next_check_at = now() + make_interval(secs => greatest(
                        least(:base * power(2, least(r.questions, 30)), :max),
                        CASE WHEN r.status = 'requested' THEN :first ELSE 0 END))
                FROM due, payment_methods m
                WHERE r.id = due.id AND m.id = r.payment_method_id
                RETURNING %s, due.woken AS by_event,
                    coalesce((SELECT at FROM steps s WHERE s.reference = r.id AND s.step = 'on_hold'), r.created_at)
                        < now() - make_interval(secs => :patience) AS too_old,
                    coalesce(r.heard_at < now() - make_interval(secs => :patience), true) AS silent"""
                .formatted(kind.table(), kind.table(), COLUMNS))
                .param("limit", limit).param("base", seconds(settle.checkBase())).param("max", seconds(settle.checkMax()))
                .param("first", seconds(settle.firstCheck())).param("patience", seconds(settle.giveUpAfter()))
                .query((row, n) -> new Claim(request(kind, row), row.getBoolean("by_event"), row.getBoolean("too_old"),
                        row.getBoolean("too_old") && row.getBoolean("silent")))
                .list();
    }

    /** An event came: look now. */
    public boolean wake(String reference) {
        for (var kind : Kind.values()) {
            if (reference.startsWith(kind.prefix())) {
                return jdbc.sql("UPDATE " + kind.table() + " SET next_check_at = now(), woken = true WHERE id = ?")
                        .param(reference).update() == 1;
            }
        }
        return false;
    }

    /**
     * The books differ about one that has ended: ask once more, as long as it takes to get an answer. {@code said} is what
     * the network said, and the same difference isn't asked about twice. One that is being asked about already, or waits
     * for a person, stays as it is.
     */
    public void askAgain(String reference, String said) {
        for (var kind : Kind.values()) {
            if (reference.startsWith(kind.prefix())) {
                jdbc.sql("UPDATE " + kind.table() + """
                         SET next_check_at = now(), asked_about = :said
                        WHERE id = :id AND next_check_at IS NULL AND status <> 'needs_person'
                          AND asked_about IS DISTINCT FROM :said""").param("id", reference).param("said", said).update();
            }
        }
    }

    /** The network knows it, and calls it this. */
    public void known(MoneyRequest request, String networkId) {
        jdbc.sql("UPDATE " + request.kind().table() + " SET network_id = ?, heard_at = now() WHERE id = ?")
                .params(networkId, request.id()).update();
    }

    /** The network moved money: this much. */
    public void moved(MoneyRequest request, String networkId, long amount) {
        jdbc.sql("UPDATE " + request.kind().table() + " SET network_id = ?, heard_at = now(), network_amount = ? WHERE id = ?")
                .params(networkId, amount, request.id()).update();
    }

    public void step(String reference, String step) {
        step(reference, step, null);
    }

    private void step(String reference, String step, String movementId) {
        jdbc.sql("INSERT INTO steps (reference, step, movement_id) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
                .params(reference, step, movementId).update();
    }

    /** On to the next state, still open. False: it has moved on already, and stays where it is. */
    @Transactional
    public boolean goOn(MoneyRequest request, Set<Status> from, Status to) {
        return move(request, from, to, null, null, null, false);
    }

    /** The money for it is on hold. False: it has moved on already. */
    @Transactional
    public boolean held(MoneyRequest cashOut, String movementId) {
        return move(cashOut, Set.of(Status.REQUESTED), Status.ON_HOLD, null, null, movementId, false);
    }

    /** The bank didn't answer the payout: ask soon, or sooner if an event says so. */
    @Transactional
    public void unanswered(MoneyRequest cashOut) {
        if (goOn(cashOut, Set.of(Status.ON_HOLD), Status.UNCONFIRMED)) {
            jdbc.sql("""
                    UPDATE cash_outs SET next_check_at = least(next_check_at, now() + make_interval(secs => ?))
                    WHERE id = ?""").params(seconds(settle.checkBase()), cashOut.id()).update();
        }
    }

    /** The wallet had no money for it. What there was is kept, for the same answer to a repeat. */
    @Transactional
    public void refused(MoneyRequest cashOut, long balance) {
        if (end(cashOut, Set.of(Status.REQUESTED), Status.REFUSED, null, null, null)) {
            jdbc.sql("UPDATE cash_outs SET refused_balance = ? WHERE id = ?").params(balance, cashOut.id()).update();
        }
    }

    public long balanceWhenRefused(MoneyRequest cashOut) {
        return jdbc.sql("SELECT refused_balance FROM cash_outs WHERE id = ?").param(cashOut.id()).query(Long.class).single();
    }

    /** It has an outcome, and there is more to find out or to do: it stays due. True as well if it was there before. */
    @Transactional
    public boolean reach(MoneyRequest request, Set<Status> from, Status to, LearnedBy learnedBy, String movementId) {
        move(request, from, to, learnedBy, null, movementId, false);
        return get(request.kind(), request.id()).status() == to;
    }

    /** It has an outcome; {@code movementId} is what the ledger wrote for it, if anything. */
    @Transactional
    public boolean end(MoneyRequest request, Set<Status> from, Status to, LearnedBy learnedBy, String reason,
                       String movementId) {
        boolean moved = move(request, from, to, learnedBy, reason, movementId, false);
        rest(request);
        return moved;
    }

    /** Nobody could say for too long how it ended. A person looks, and we go on asking. */
    @Transactional
    public boolean noOutcome(MoneyRequest request, Set<Status> from) {
        return move(request, from, Status.NEEDS_PERSON, null, null, null, true);
    }

    /** What needs a person for another reason than {@link #noOutcome} stays with them. */
    private boolean move(MoneyRequest request, Set<Status> from, Status to, LearnedBy learnedBy, String reason,
                         String movementId, boolean noOutcome) {
        boolean moved = jdbc.sql("UPDATE " + request.kind().table() + """
                 SET status = :to, learned_by = coalesce(:learned, learned_by), reason_code = coalesce(:reason, reason_code),
                    no_outcome = :noOutcome
                WHERE id = :id AND status IN (:from) AND (status <> 'needs_person' OR no_outcome)""")
                .param("to", to.key()).param("learned", learnedBy == null ? null : learnedBy.key())
                .param("reason", reason).param("noOutcome", noOutcome).param("id", request.id())
                .param("from", from.stream().map(Status::key).toList()).update() == 1;
        if (moved) {
            step(request.id(), to.key(), movementId);
        }
        return moved;
    }

    /**
     * Nothing more to ask about one that has ended, unless an event came since {@code request} was read, or somebody else
     * is asking by now.
     */
    public void rest(MoneyRequest request) {
        jdbc.sql("UPDATE " + request.kind().table() + " SET next_check_at = NULL"
                        + " WHERE id = :id AND questions = :questions AND NOT woken AND NOT no_outcome"
                        + " AND status NOT IN (:open)")
                .param("id", request.id()).param("questions", request.questions()).param("open", OPEN).update();
    }

    // ── rows ──

    private static MoneyRequest request(Kind kind, ResultSet row) throws SQLException {
        var method = new PaymentMethod(row.getString("method_id"), row.getString("method_network_id"),
                row.getString("method_kind"), row.getString("brand"), row.getString("last4"),
                instant(row, "method_created_at"));
        return new MoneyRequest(kind, row.getString("id"), row.getString("user_id"), row.getString("account_id"),
                row.getLong("amount"), method, Status.of(row.getString("status")), row.getBoolean("no_outcome"),
                row.getString("learned_by"), row.getString("reason_code"), row.getObject("network_amount", Long.class), row.getInt("questions"),
                instant(row, "next_check_at"), row.getString("traceparent"), instant(row, "created_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var at = row.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }
}
