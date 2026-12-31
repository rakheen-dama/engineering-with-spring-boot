package com.engineeringwithspringboot.showcase.topk.loaningest.loans;

import com.engineeringwithspringboot.showcase.topk.loaningest.IngestProperties;
import com.engineeringwithspringboot.showcase.topk.loaningest.kafka.LoanEvent;
import com.engineeringwithspringboot.showcase.topk.loaningest.loans.Loans.Loan;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.InvalidInput;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.InvalidInput.Problem;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Times;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * What may be handed in (contracts/openapi/handing-in.yaml, contracts/windows.md). First whether everything is as the API
 * describes it, then the times: all loans of a request, or none.
 */
@Component
class Checks {

    static final String IDEMPOTENCY_KEY = "[A-Za-z0-9_.:-]{1,64}";
    static final String TITLE_ID = "[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}";
    static final String TIME = "\\d{4}-\\d\\d-\\d\\dT([01]\\d|2[0-3]):[0-5]\\d:[0-5]\\d(\\.\\d{1,9})?(Z|[+-]\\d\\d:\\d\\d)";

    private static final Pattern KEYS = Pattern.compile(IDEMPOTENCY_KEY);
    private static final Pattern TITLE_IDS = Pattern.compile(TITLE_ID);
    private static final Pattern TIMES = Pattern.compile(TIME);
    /** An answer names this many problems and no more: it would be larger than the request. */
    private static final int NAMED = 20;

    private final IngestProperties properties;

    Checks(IngestProperties properties) {
        this.properties = properties;
    }

    /** The loans as they go on, each time cut to the millisecond. */
    List<LoanEvent> check(String idempotencyKey, List<Loan> loans, Instant receivedAt) {
        var problems = new ArrayList<Problem>();
        if (idempotencyKey == null || !KEYS.matcher(idempotencyKey).matches()) {
            problems.add(new Problem("Idempotency-Key", "must be 1 to 64 letters, digits or _ . : -"));
        }
        var lent = lent(loans, problems);
        if (!problems.isEmpty()) {
            throw new InvalidInput(problems.subList(0, Math.min(NAMED, problems.size())));
        }
        var received = receivedAt.truncatedTo(ChronoUnit.MILLIS);
        checkAge(lent, received);
        var events = new ArrayList<LoanEvent>(lent.size());
        for (int i = 0; i < lent.size(); i++) {
            events.add(new LoanEvent(loans.get(i).titleId(), Times.text(lent.get(i)), Times.text(received)));
        }
        return events;
    }

    /** When each was lent. Complete only if there are no problems. */
    private List<Instant> lent(List<Loan> loans, List<Problem> problems) {
        if (loans == null || loans.isEmpty() || loans.size() > properties.maxLoans()) {
            problems.add(new Problem("loans", "must be a list of 1 to " + properties.maxLoans() + " loans"));
            return List.of();
        }
        var lent = new ArrayList<Instant>(loans.size());
        for (int i = 0; i < loans.size(); i++) {
            var loan = loans.get(i);
            if (loan == null) {
                problems.add(new Problem("loans[" + i + "]", "must be a loan"));
                continue;
            }
            if (loan.titleId() == null || !TITLE_IDS.matcher(loan.titleId()).matches()) {
                problems.add(new Problem("loans[" + i + "].titleId",
                        "must be 1 to 64 letters, digits or _ . : -, a letter or a digit first"));
            }
            var time = time(loan.loanedAt());
            if (time == null) {
                problems.add(new Problem("loans[" + i + "].loanedAt",
                        "must be a time that exists, with Z or an offset, such as 2026-12-30T13:58:20Z"));
            }
            lent.add(time);
        }
        return lent;
    }

    private static Instant time(String text) {
        if (text == null || !TIMES.matcher(text).matches()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(text).toInstant().truncatedTo(ChronoUnit.MILLIS);
        } catch (DateTimeException e) {
            return null;                                           // 30 February, or an offset of 40 hours
        }
    }

    /**
     * Too old, and Postgres might not know such a date, a sheet that is final would change, and a repeat might not be known as one
     * any more. Too far ahead, and the board would wait for it.
     */
    private void checkAge(List<Instant> lent, Instant receivedAt) {
        var oldest = receivedAt.minus(properties.oldest());
        var latest = receivedAt.plus(properties.maxAhead());
        Code code = null;
        var refused = new ArrayList<Integer>();
        for (int i = 0; i < lent.size(); i++) {
            boolean tooOld = lent.get(i).isBefore(oldest);
            if (tooOld || lent.get(i).isAfter(latest)) {
                refused.add(i);
                code = code != null ? code : tooOld ? Code.TOO_OLD : Code.CLOCK_AHEAD;
            }
        }
        if (code != null) {
            throw new Refused(code).with("refused", refused);
        }
    }
}
