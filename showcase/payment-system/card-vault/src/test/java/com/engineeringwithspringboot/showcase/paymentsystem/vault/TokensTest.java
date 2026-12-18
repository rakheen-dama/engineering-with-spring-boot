package com.engineeringwithspringboot.showcase.paymentsystem.vault;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.TestCards;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** From an encrypted card to a token (contracts/card-fields.md). */
class TokensTest extends VaultTest {

    @Test
    void anEncryptedCardBecomesAToken() {
        var number = TestCards.fresh();

        var answer = tokenize(plaintext(number, 12, 2040, "123", now()));

        assertThat(answer.status()).isEqualTo(201);
        assertThat(answer.text("id")).matches("tok_[0-9A-Za-z]{24}");
        assertThat(answer.text("object")).isEqualTo("token");
        assertThat(answer.body().get("card").toString()).isEqualTo("{\"brand\":\"visa\",\"last4\":\"" + number.substring(12)
                + "\",\"expMonth\":12,\"expYear\":2040}");
        assertThat(row(answer.text("id"))).isEqualTo(new Row(true, false, false, null, number.substring(12)));
        assertThat(jdbc.sql("SELECT data_key_id FROM cards WHERE token = ?").param(answer.text("id")).query(String.class)
                .single()).startsWith("dk_");
    }

    @Test
    void aPlainCardIsAnUnknownField() {
        for (var body : List.of("{\"card\":{\"number\":\"4242424242424242\"}}", "{\"number\":\"4242424242424242\"}", "{}",
                "{\"encryptedCard\":{\"version\":2,\"keyId\":\"k\",\"ciphertext\":\"c\"}}")) {
            var answer = post("/v1/tokens", GATEWAY, MERCHANT, body);
            assertThat(answer.status()).isEqualTo(400);
            assertThat(answer.text("code")).isEqualTo("invalid-request");
        }
    }

    @Test
    void whatCantBeDecryptedIsUnreadable() {
        var key = key();
        var good = encrypt(key.get("jwk"), plaintext(TestCards.fresh(), 12, 2040, "123", now()));
        assertUnreadable(tokenize("key_other", good));
        assertUnreadable(tokenize(key.get("keyId").asString(), "not base64!"));
        assertUnreadable(tokenize(key.get("keyId").asString(), "AAAA" + good.substring(4)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "{}", "{\"number\":\"4242424242424242\"}",
            "{\"number\":4242424242424242,\"expMonth\":12,\"expYear\":2040,\"cvc\":\"123\",\"issuedAt\":1}",
            "{\"number\":\"4242424242424242\",\"expMonth\":12.5,\"expYear\":2040,\"cvc\":\"123\",\"issuedAt\":1}"})
    void whatIsntACardIsUnreadable(String plaintext) {
        assertUnreadable(tokenize(plaintext));
    }

    private static void assertUnreadable(Answer answer) {
        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.text("code")).isEqualTo("card-unreadable");
        assertThat(answer.text("detail")).isEqualTo("the encrypted card can't be read");
    }

    @ParameterizedTest
    @CsvSource({"-901, 400", "-890, 201", "50, 201", "70, 400"})
    void aCardEncryptedTooLongAgoOrInTheFutureIsRefused(long age, int status) {
        var answer = tokenize(plaintext(TestCards.fresh(), 12, 2040, "123", now() + age));

        assertThat(answer.status()).isEqualTo(status);
        if (status == 400) {
            assertThat(answer.text("code")).isEqualTo("card-too-old");
        }
    }

    @ParameterizedTest
    @CsvSource({"4242424242424241, 12, 2040, 123, number", "42424242424, 12, 2040, 123, number",
            "42424242424242424242, 12, 2040, 123, number", "4242 4242 4242 4242, 12, 2040, 123, number",
            "4242424242424242, 13, 2040, 123, expiry", "4242424242424242, 0, 2040, 123, expiry",
            "4242424242424242, 11, 2026, 123, expiry", "4242424242424242, 12, 40, 123, expiry",
            "4242424242424242, 12, 2040, 12, cvc", "4242424242424242, 12, 2040, 12a, cvc"})
    void aWrongCardNamesTheField(String number, int month, int year, String cvc, String field) {
        var answer = tokenize(plaintext(number, month, year, cvc, now()));

        assertThat(answer.status()).isEqualTo(422);
        assertThat(answer.text("code")).isEqualTo("card-invalid");
        assertThat(answer.body().get("errors")).singleElement()
                .satisfies(error -> assertThat(error.get("field").asString()).isEqualTo(field));
    }
}
