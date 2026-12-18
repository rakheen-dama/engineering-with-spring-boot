package com.engineeringwithspringboot.showcase.digitalwallet.funding.books;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Requests;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.PollLog;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused.Code;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Compares the books with the network, when asked and on a schedule, one at a time, and keeps what it found. */
@Component
class NetworkChecks {

    private static final Logger log = LoggerFactory.getLogger(NetworkChecks.class);

    private record Run(long id, Instant startedAt) {
    }

    private final JdbcClient jdbc;
    private final Comparison comparison;
    private final Requests requests;
    private final JsonMapper json;
    private final Duration recheckAfter;
    private final Duration limit;
    private final PollLog polls = new PollLog(log, "comparing with the network");

    NetworkChecks(JdbcClient jdbc, Comparison comparison, Requests requests, JsonMapper json, FundingProperties properties) {
        this.jdbc = jdbc;
        this.comparison = comparison;
        this.requests = requests;
        this.json = json;
        this.recheckAfter = properties.books().recheckAfter();
        this.limit = properties.books().limit();
    }

    Optional<NetworkCheck> last() {
        return jdbc.sql("SELECT result FROM network_checks WHERE finished_at IS NOT NULL ORDER BY id DESC LIMIT 1")
                .query(String.class).optional().map(result -> json.readValue(result, NetworkCheck.class));
    }

    /** No database connection is held while the network is read: the unfinished row says that a check is under way. */
    NetworkCheck check() {
        var run = start();
        try {
            var deadline = run.startedAt().plus(limit);
            var reading = comparison.read(deadline);
            if (reading.raisesDoubts()) {
                Thread.sleep(recheckAfter);
                reading = comparison.read(deadline).after(reading);
            }
            return finish(run, reading);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            abandon(run);
            throw new Refused(Code.NETWORK_UNAVAILABLE, "the comparison was interrupted");
        } catch (RuntimeException e) {
            abandon(run);
            throw e;
        }
    }

    private void abandon(Run run) {
        jdbc.sql("DELETE FROM network_checks WHERE id = ? AND finished_at IS NULL").param(run.id()).update();
    }

    /** One that began longer ago than any check may take has lost its process. */
    private Run start() {
        jdbc.sql("DELETE FROM network_checks WHERE finished_at IS NULL AND started_at < now() - make_interval(secs => ?)")
                .param(2.0 * limit.toSeconds()).update();
        return jdbc.sql("INSERT INTO network_checks DEFAULT VALUES ON CONFLICT DO NOTHING RETURNING id, started_at")
                .query((row, n) -> new Run(row.getLong("id"), row.getObject("started_at", OffsetDateTime.class).toInstant()))
                .optional().orElseThrow(() -> new Refused(Code.CHECK_RUNNING, "a comparison is under way; wait for it"));
    }

    private NetworkCheck finish(Run run, Reading reading) {
        var check = new NetworkCheck(run.id(), run.startedAt(), Instant.now(), !reading.raisesDoubts(), reading.charged(),
                reading.paidOut(), reading.onHold(), reading.differences(), reading.unexplained());
        jdbc.sql("UPDATE network_checks SET finished_at = now(), result = cast(? AS jsonb) WHERE id = ?")
                .params(json.writeValueAsString(check), run.id()).update();
        // An event we never got may be all that is missing, as when the bank sends something back while we are away.
        reading.differences().stream().filter(d -> d.why() == NetworkCheck.Why.unexplained && d.here() != 0)
                .forEach(d -> requests.askAgain(d.reference(), reading.said().get(d.reference())));
        return check;
    }

    /** Soon after a start too: whatever the network told us while we were away is lost by then. */
    @Scheduled(initialDelayString = "${funding.books.first-after}", fixedDelayString = "${funding.books.interval}")
    void onSchedule() {
        polls.poll(() -> {
            try {
                var check = check();
                if (!check.agrees()) {
                    log.error("the books don't agree with the network: {} cents unexplained, on hold {} (ledger) and {} (us)",
                            check.unexplained(), check.onHold().ledger(), check.onHold().openCashOuts());
                }
            } catch (Refused e) {
                log.warn("the books were not compared with the network this time: {}", e.getMessage());
            }
        });
    }
}
