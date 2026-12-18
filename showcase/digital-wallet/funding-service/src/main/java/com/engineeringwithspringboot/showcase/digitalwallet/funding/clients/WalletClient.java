package com.engineeringwithspringboot.showcase.digitalwallet.funding.clients;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Http;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused.Code;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** wallet-service's {@code /internal} (contracts/openapi/postings-api.yaml). It keeps the money; we say what happened to it. */
@Component
public class WalletClient {

    private static final Set<String> REFUSALS = Set.of("not-found", "insufficient-funds", "movement-recorded",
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

    /** Two tries under one key. A {@link ClearNo} is final for this step. Answers with the movement's id. */
    public String post(Step step, String accountId, long amount, String reference) {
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
