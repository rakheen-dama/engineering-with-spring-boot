package com.engineeringwithspringboot.showcase.paymentsystem.vault.network;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.cards.Cards;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.network.NetworkClient.Answer;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.Refused.Code;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

/**
 * One charge: spend the token, ask the network, erase the number, and only then answer. Whatever the network says, or if
 * it says nothing, the number goes; if this process dies first, {@code CardSweeper} erases it.
 */
@Service
public class Authorizations {

    /** @param merchantId whose token it must be */
    public record Charge(String reference, String order, String merchantId, long amount, String currency, String token) {
    }

    /** @param cardErasedAfterMs from the network's answer to the erased row's commit; null if erasing it failed */
    public record Outcome(String status, String brand, String last4, String authCode, String declineCode,
                          Long cardErasedAfterMs) {
    }

    private static final Logger log = LoggerFactory.getLogger(Authorizations.class);

    private final Cards cards;
    private final NetworkClient network;

    Authorizations(Cards cards, NetworkClient network) {
        this.cards = cards;
        this.network = network;
    }

    public Outcome authorize(Charge charge) {
        var card = cards.claim(charge.merchantId(), charge.token(), charge.reference());
        Optional<Answer> answered;
        Long erasedAfterMs;
        try {
            answered = network.authorize(new NetworkClient.Request(charge.reference(), charge.order(),
                    charge.merchantId(), card.number(), card.expMonth(), card.expYear(), charge.amount(),
                    charge.currency()));
        } finally {
            erasedAfterMs = erase(card);
        }
        var answer = answered.orElseThrow(() -> new Refused(Code.NETWORK_NO_ANSWER,
                "the card network didn't answer: it may or may not have charged")
                .with("brand", card.brand()).with("last4", card.last4()));
        var status = answer.approved() ? "approved" : "declined";
        log.info("{}: {}", charge.reference(), status);
        return new Outcome(status, card.brand(), card.last4(), answer.authCode(), answer.declineCode(), erasedAfterMs);
    }

    /** A failure to erase must not cost us the network's answer: the sweeper tries again in seconds. */
    private Long erase(Cards.Card card) {
        long ended = System.nanoTime();
        try {
            cards.erase(card.token());
            return Duration.ofNanos(System.nanoTime() - ended).toMillis();
        } catch (DataAccessException | TransactionException e) {
            log.warn("a card number wasn't erased after its charge; the sweeper will: {}", e.getClass().getSimpleName());
            return null;
        }
    }
}
