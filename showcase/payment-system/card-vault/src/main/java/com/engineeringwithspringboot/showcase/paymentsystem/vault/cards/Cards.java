package com.engineeringwithspringboot.showcase.paymentsystem.vault.cards;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.VaultProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.cards.DataKey.Sealed;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.Refused.Code;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Cards by token. A token is good for one charge: {@link #claim} spends it and hands out the number, {@link #erase}
 * follows when the charge's network call has ended. What nobody erased, {@link CardSweeper} does.
 */
@Repository
public class Cards {

    public record Token(String id, String brand, String last4, int expMonth, int expYear) {
    }

    /** A card with its number, in memory for the length of one charge. */
    public record Card(String token, String number, int expMonth, int expYear, String brand, String last4) {

        @Override
        public String toString() {
            return "Card[**** " + last4 + "]";
        }
    }

    private record Claimed(String brand, String last4, int expMonth, int expYear, byte[] numberCiphertext,
                           byte[] numberNonce) {
    }

    private record Known(String brand, String last4, boolean used) {
    }

    private final JdbcClient jdbc;
    private final DataKey dataKey;
    private final CardReader reader;
    private final Duration tokenTtl;

    Cards(JdbcClient jdbc, DataKey dataKey, CardReader reader, VaultProperties properties) {
        this.jdbc = jdbc;
        this.dataKey = dataKey;
        this.reader = reader;
        this.tokenTtl = properties.tokenTtl();
    }

    public Token tokenize(String merchantId, String keyId, String ciphertext) {
        var card = reader.read(keyId, ciphertext);
        var number = card.number();
        var token = new Token(Ids.next("tok_"), CardNumbers.brand(number), number.substring(number.length() - 4),
                card.expMonth(), card.expYear());
        var sealed = dataKey.seal(number.getBytes(StandardCharsets.UTF_8), token.id());
        jdbc.sql("""
                INSERT INTO cards (token, merchant_id, brand, last4, exp_month, exp_year, number_ciphertext, number_nonce,
                                   data_key_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(token.id(), merchantId, token.brand(), token.last4(), token.expMonth(), token.expYear(),
                        sealed.ciphertext(), sealed.nonce(), dataKey.id())
                .update();
        return token;
    }

    /**
     * Spends the token for {@code reference}. One conditional update, so of charges that come together one gets the
     * number; committed before the network is asked, so a token whose charge died with its process stays spent.
     */
    public Card claim(String merchantId, String token, String reference) {
        return jdbc.sql("""
                UPDATE cards SET used_at = now(), reference = ?
                WHERE token = ? AND merchant_id = ? AND used_at IS NULL AND number_ciphertext IS NOT NULL
                  AND data_key_id = ? AND created_at > now() - ? * interval '1 millisecond'
                RETURNING brand, last4, exp_month, exp_year, number_ciphertext, number_nonce""")
                .params(reference, token, merchantId, dataKey.id(), tokenTtl.toMillis())
                .query(Claimed.class).optional()
                .map(c -> new Card(token, open(c, token), c.expMonth(), c.expYear(), c.brand(), c.last4()))
                .orElseThrow(() -> unusable(merchantId, token));
    }

    private String open(Claimed card, String token) {
        return new String(dataKey.open(new Sealed(card.numberCiphertext(), card.numberNonce()), token),
                StandardCharsets.UTF_8);
    }

    private Refused unusable(String merchantId, String token) {
        var known = jdbc.sql("SELECT brand, last4, used_at IS NOT NULL AS used FROM cards WHERE token = ? AND merchant_id = ?")
                .params(token, merchantId).query(Known.class).optional();
        var refused = new Refused(Code.TOKEN_UNUSABLE, "the token can't be used for a charge");
        return known.map(k -> refused.with("reason", k.used() ? "used" : "expired").with("brand", k.brand())
                        .with("last4", k.last4()))
                .orElseGet(() -> refused.with("reason", "unknown").with("brand", null).with("last4", null));
    }

    public void erase(String token) {
        jdbc.sql("""
                UPDATE cards SET number_ciphertext = NULL, number_nonce = NULL, erased_at = now()
                WHERE token = ? AND number_ciphertext IS NOT NULL""").param(token).update();
    }

    /** Numbers spent longer than {@code longestCharge} ago (whoever spent them is gone) or never used in time. */
    int eraseLeftovers(Duration longestCharge) {
        return jdbc.sql("""
                UPDATE cards SET number_ciphertext = NULL, number_nonce = NULL, erased_at = now()
                WHERE number_ciphertext IS NOT NULL
                  AND (used_at < now() - ? * interval '1 millisecond' OR created_at < now() - ? * interval '1 millisecond')""")
                .params(longestCharge.toMillis(), tokenTtl.plus(longestCharge).toMillis()).update();
    }

    int deleteErasedBefore(Duration age) {
        return jdbc.sql("DELETE FROM cards WHERE erased_at < now() - ? * interval '1 millisecond'")
                .param(age.toMillis()).update();
    }
}
