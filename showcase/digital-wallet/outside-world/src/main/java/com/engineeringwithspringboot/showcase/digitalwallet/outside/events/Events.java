package com.engineeringwithspringboot.showcase.digitalwallet.outside.events;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.OutsideProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.faults.Faults;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.faults.Faults.Once;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Ids;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the network tells Pennywell about its charges and payouts. An event is written with the change it is about; the
 * faults decide then whether it is lost or comes twice. While the network is quiet, every event that would be sent is lost.
 */
@Component
public class Events {

    /** The charge or payout as it was then. */
    public record Subject(String id, String reference, long amount, String status) {
    }

    public record Recorded(String id, String type, String reference, String state, int attempts, Instant createdAt,
                           Instant deliveredAt) {
    }

    /** One try to send one event. Only the newest try says how it went. */
    record Attempt(long seq, String id, String body, int number, String traceparent) {
    }

    private record Body(String id, String type, long created, Map<String, Subject> data) {
    }

    private final JdbcClient db;
    private final Faults faults;
    private final JsonMapper json;
    private final OutsideProperties.Events properties;

    Events(JdbcClient db, Faults faults, JsonMapper json, OutsideProperties properties) {
        this.db = db;
        this.faults = faults;
        this.json = json;
        this.properties = properties.events();
    }

    /** Part of the transaction that changed the charge or payout. */
    public void about(String type, Subject subject, String traceparent) {
        var lost = faults.quiet() || faults.take(Once.LOSE_NEXT_EVENT);
        add(type, subject, traceparent, lost);
        if (!lost && faults.take(Once.REPEAT_NEXT_EVENT)) {
            add(type, subject, traceparent, false);
        }
    }

    private void add(String type, Subject subject, String traceparent, boolean lost) {
        var id = Ids.next("evt_");
        var body = new Body(id, type, Instant.now().getEpochSecond(), Map.of("object", subject));
        db.sql("""
                INSERT INTO events (id, type, reference, body, state, traceparent)
                VALUES (:id, :type, :reference, :body, :state, :trace)""")
                .param("id", id).param("type", type).param("reference", subject.reference())
                .param("body", json.writeValueAsString(body)).param("state", lost ? "lost" : "waiting")
                .param("trace", traceparent).update();
    }

    /** Takes up to {@code limit} that are due. A try nobody reported on comes back when its time is over. */
    @Transactional
    public List<Attempt> claimDue(int limit) {
        if (faults.quiet()) {
            db.sql("UPDATE events SET state = 'lost' WHERE state = 'waiting' AND next_attempt_at <= now()").update();
            return List.of();
        }
        db.sql("UPDATE events SET state = 'given_up' WHERE state = 'waiting' AND next_attempt_at <= now() AND attempts >= :max")
                .param("max", properties.attempts()).update();
        return db.sql("""
                UPDATE events SET attempts = attempts + 1, next_attempt_at = now() + make_interval(secs => :lease)
                WHERE seq IN (SELECT seq FROM events WHERE state = 'waiting' AND next_attempt_at <= now()
                              ORDER BY seq LIMIT :limit FOR UPDATE SKIP LOCKED)
                RETURNING *""").param("lease", lease()).param("limit", limit).query(Events::attempt).list().stream()
                .sorted(Comparator.comparingLong(Attempt::seq)).toList();
    }

    List<Long> lost() {
        return db.sql("SELECT seq FROM events WHERE state = 'lost' ORDER BY seq").query(Long.class).list();
    }

    /** Empty when somebody else is sending it already. */
    Optional<Attempt> claimLost(long seq) {
        return db.sql("""
                UPDATE events SET state = 'waiting', attempts = attempts + 1,
                    next_attempt_at = now() + make_interval(secs => :lease)
                WHERE seq = :seq AND state = 'lost' RETURNING *""").param("lease", lease()).param("seq", seq)
                .query(Events::attempt).optional();
    }

    /** Hands a lost one to whoever sends what is due. True unless it was no longer lost. */
    boolean sendLater(long seq) {
        return db.sql("UPDATE events SET state = 'waiting', next_attempt_at = now() WHERE seq = :seq AND state = 'lost'")
                .param("seq", seq).update() == 1;
    }

    void delivered(Attempt attempt) {
        db.sql("""
                UPDATE events SET state = 'delivered', delivered_at = now()
                WHERE seq = :seq AND state = 'waiting' AND attempts = :number""")
                .param("seq", attempt.seq()).param("number", attempt.number()).update();
    }

    void notDelivered(Attempt attempt) {
        var last = attempt.number() >= properties.attempts();
        db.sql("""
                UPDATE events SET state = :state, next_attempt_at = now() + make_interval(secs => :wait)
                WHERE seq = :seq AND state = 'waiting' AND attempts = :number""")
                .param("state", last ? "given_up" : "waiting").param("wait", seconds(wait(attempt.number())))
                .param("seq", attempt.seq()).param("number", attempt.number()).update();
    }

    public List<Recorded> latest(String reference) {
        var sql = reference == null ? " ORDER BY seq DESC LIMIT 50" : " WHERE reference = :reference ORDER BY seq DESC";
        return db.sql("SELECT id, type, reference, state, attempts, created_at, delivered_at FROM events" + sql)
                .param("reference", reference).query((rs, n) -> new Recorded(rs.getString(1), rs.getString(2),
                        rs.getString(3), rs.getString(4), rs.getInt(5), rs.getTimestamp(6).toInstant(),
                        rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant())).list();
    }

    /** 1 s after the first try, doubled after each, up to the longest. */
    private Duration wait(int tries) {
        long millis = properties.backoff().toMillis() << Math.min(tries - 1, 20);
        return Duration.ofMillis(Math.min(millis, properties.maxBackoff().toMillis()));
    }

    /** Longer than a try can take. */
    private double lease() {
        return seconds(properties.timeout().plusSeconds(5));
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }

    private static Attempt attempt(ResultSet row, int number) throws SQLException {
        return new Attempt(row.getLong("seq"), row.getString("id"), row.getString("body"), row.getInt("attempts"),
                row.getString("traceparent"));
    }
}
