package com.engineeringwithspringboot.showcase.paymentsystem.vault.cards;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.VaultProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.Refused.Code;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Opens what the card fields encrypted and checks the card (contracts/card-fields.md, "The encrypted card"). */
@Component
class CardReader {

    private static final Duration CLOCK_AHEAD = Duration.ofMinutes(1);

    /** The plaintext. */
    record CardDetails(String number, Integer expMonth, Integer expYear, String cvc, Long issuedAt) {

        boolean complete() {
            return number != null && expMonth != null && expYear != null && cvc != null && issuedAt != null;
        }

        @Override
        public String toString() {
            return "CardDetails[****]";
        }
    }

    record Problem(String field, String message) {
    }

    private final CardKeys keys;
    private final JsonMapper json;
    private final Duration maxAge;

    CardReader(CardKeys keys, JsonMapper json, VaultProperties properties) {
        this.keys = keys;
        this.json = json;
        this.maxAge = properties.tokenTtl();
    }

    CardDetails read(String keyId, String ciphertext) {
        var card = keys.decrypt(keyId, ciphertext).map(this::parse).orElseThrow(CardReader::unreadable);
        checkAge(card.issuedAt());
        var problems = problems(card);
        if (!problems.isEmpty()) {
            throw new Refused(Code.CARD_INVALID, "the card's details are wrong").with("errors", problems);
        }
        return card;
    }

    /** The parser's own message may quote the plaintext, so it goes nowhere. */
    private CardDetails parse(byte[] plaintext) {
        try {
            var card = json.readValue(plaintext, CardDetails.class);
            if (card != null && card.complete()) {
                return card;
            }
        } catch (JacksonException e) {
            // answered below
        }
        throw unreadable();
    }

    private void checkAge(long issuedAt) {
        long age = Instant.now().getEpochSecond() - issuedAt;
        if (age > maxAge.toSeconds() || age < -CLOCK_AHEAD.toSeconds()) {
            throw new Refused(Code.CARD_TOO_OLD, "the card was encrypted too long ago; encrypt it again");
        }
    }

    private static List<Problem> problems(CardDetails card) {
        var problems = new ArrayList<Problem>();
        if (!card.number().matches("[0-9]{12,19}") || !CardNumbers.luhn(card.number())) {
            problems.add(new Problem("number", "is not a card number"));
        }
        if (card.expMonth() < 1 || card.expMonth() > 12 || card.expYear() < 1000 || card.expYear() > 9999) {
            problems.add(new Problem("expiry", "is not a month and a four-digit year"));
        } else if (YearMonth.of(card.expYear(), card.expMonth()).isBefore(YearMonth.now(ZoneOffset.UTC))) {
            problems.add(new Problem("expiry", "is in the past"));
        }
        if (!card.cvc().matches("[0-9]{3,4}")) {
            problems.add(new Problem("cvc", "must be 3 or 4 digits"));
        }
        return problems;
    }

    private static Refused unreadable() {
        return new Refused(Code.CARD_UNREADABLE, "the encrypted card can't be read");
    }
}
