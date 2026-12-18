package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account.FUNDING;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account.ON_HOLD;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account.PAID_OUT;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * A movement of money as it was asked for. Amounts, names and who may ask are checked before this.
 *
 * @param owner     whose movement it is, and who is told: who is paid, or who tops up or cashes out
 * @param reference funding-service's top-up or cash-out; null for a transfer
 */
public record Posting(Kind kind, Account from, Account to, Account owner, long amount, String note, String reference,
                      IdempotencyKey key) {

    public static Posting transfer(Account from, Account to, long amount, String note, IdempotencyKey key) {
        return new Posting(Kind.TRANSFER, from, to, to, amount, note, null, key);
    }

    /** What funding-service asks for: {@code owner}'s money comes from or goes to the outside world. */
    public static Posting outside(Kind kind, Account owner, long amount, String reference, IdempotencyKey key) {
        return switch (kind) {
            case TOP_UP -> new Posting(kind, FUNDING, owner, owner, amount, null, reference, key);
            case CASH_OUT_HOLD -> new Posting(kind, owner, ON_HOLD, owner, amount, null, reference, key);
            case CASH_OUT_PAID -> new Posting(kind, ON_HOLD, PAID_OUT, owner, amount, null, reference, key);
            case CASH_OUT_GIVEN_BACK -> new Posting(kind, ON_HOLD, owner, owner, amount, null, reference, key);
            case CASH_OUT_RETURNED -> new Posting(kind, PAID_OUT, owner, owner, amount, null, reference, key);
            case TRANSFER -> throw new IllegalArgumentException("a transfer stays inside the wallet");
        };
    }

    /** What the same request must repeat exactly. Lengths keep one field's text from reading as another's. */
    String hash() {
        var text = new StringBuilder();
        for (var field : new String[] {kind.key(), from.id(), to.id(), owner.id(), Long.toString(amount), note, reference}) {
            text.append(field == null ? -1 : field.length()).append(':').append(field == null ? "" : field);
        }
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
