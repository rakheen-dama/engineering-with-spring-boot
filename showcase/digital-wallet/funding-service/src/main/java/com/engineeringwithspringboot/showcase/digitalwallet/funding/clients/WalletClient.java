package com.engineeringwithspringboot.showcase.digitalwallet.funding.clients;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Http;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused.Code;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** wallet-service's {@code /internal} (contracts/openapi/postings-api.yaml). It keeps the money; we say what happened to it. */
@Component
public class WalletClient {

    private static final String RECORDED = "movement-recorded";
    private static final Set<String> REFUSALS = Set.of("not-found", "insufficient-funds", RECORDED,
            "cash-out-not-held", "cash-out-not-paid", "idempotency-key-reused");

    /** One step of a top-up or cash-out. */
    public enum Step {
        TOP_UP, CASH_OUT_HOLD, CASH_OUT_PAID, CASH_OUT_GIVEN_BACK, CASH_OUT_RETURNED;

        String kind() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** The same for every try, whoever makes it: each step of a reference is posted once. */
        String key(String reference) {
            return kind().replace('_', '-') + ":" + reference;
        }
    }

    record Posting(String kind, String accountId, long amount, String reference) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Posted(String movementId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RecordedStep(String kind, String accountId, long amount, String movementId) {

        boolean is(Step step, String accountId, long amount) {
            return step.kind().equals(kind) && accountId.equals(this.accountId) && amount == this.amount
                    && movementId != null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Recorded(List<RecordedStep> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Account(String accountId) {
    }

    /** What the ledger has booked with the outside world. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Totals(Long toppedUp, Long onHold, Long paidOut) {
    }

    private final Upstream wallet = new Upstream(LoggerFactory.getLogger(WalletClient.class), "the wallet", REFUSALS);
    private final RestClient accounts;
    private final RestClient postings;
    private final RestClient totals;

    WalletClient(RestClient.Builder builder, FundingProperties properties) {
        var settings = properties.wallet();
        this.accounts = client(builder, settings, settings.accountTimeout());
        this.postings = client(builder, settings, settings.postingTimeout());
        this.totals = client(builder, settings, settings.totalsTimeout());
    }

    private static RestClient client(RestClient.Builder builder, FundingProperties.Wallet settings, Duration deadline) {
        return Http.client(builder.clone().defaultHeader("X-Caller-Token", settings.token()), settings.url(),
                settings.connectTimeout(), deadline);
    }

    /** The account of who is calling, or a refusal for them: this comes before anything is recorded. */
    public String accountOf(String userId) {
        try {
            return wallet.ask(() -> {
                var account = accounts.get().uri("/internal/accounts/{userId}", userId).retrieve().body(Account.class);
                return account == null ? null : account.accountId();
            });
        } catch (ClearNo no) {
            throw new Refused(Code.PERSON_UNKNOWN, "nobody has this account");
        } catch (NoAnswer e) {
            throw new Refused(Code.WALLET_UNAVAILABLE, "the wallet isn't answering; nothing was recorded");
        }
    }

    /**
     * Two tries under one key. Answers with the movement's id. A {@link ClearNo} is final for this step. "Recorded already"
     * isn't one yet: it may be this very step, from a try we gave up on, so we look at what is recorded.
     */
    public String post(Step step, String accountId, long amount, String reference) {
        try {
            return send(step, accountId, amount, reference);
        } catch (ClearNo no) {
            if (!no.code().equals(RECORDED)) {
                throw no;
            }
            return recorded(reference).stream().filter(done -> done.is(step, accountId, amount)).findFirst()
                    .map(RecordedStep::movementId).orElseThrow(() -> no);
        }
    }

    private List<RecordedStep> recorded(String reference) {
        return wallet.ask(() -> {
            var answer = accounts.get().uri("/internal/postings?reference={reference}", reference).retrieve()
                    .body(Recorded.class);
            return answer == null || answer.items() == null ? null : answer.items();
        });
    }

    private String send(Step step, String accountId, long amount, String reference) {
        return wallet.askTwice(() -> {
            var posted = postings.post().uri("/internal/postings")
                .header("Idempotency-Key", step.key(reference))
                .body(new Posting(step.kind(), accountId, amount, reference)).retrieve().body(Posted.class);
            return posted == null ? null : posted.movementId();
        });
    }

    public Totals totals() {
        return wallet.ask(() -> {
            var answer = totals.get().uri("/internal/totals").retrieve().body(Totals.class);
            return answer == null || answer.toppedUp() == null || answer.onHold() == null || answer.paidOut() == null
                    ? null : answer;
        });
    }
}
