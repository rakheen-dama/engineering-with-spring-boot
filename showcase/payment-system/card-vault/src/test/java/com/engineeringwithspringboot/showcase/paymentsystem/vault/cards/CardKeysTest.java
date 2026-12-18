package com.engineeringwithspringboot.showcase.paymentsystem.vault.cards;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CardKeysTest {

    @Test
    void decryptsWhatABrowserEncrypted() throws Exception {
        var vector = JsonMapper.builder().build()
                .readTree(Files.readString(Path.of("../contracts/vectors/encrypted-card.json")));
        var key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(
                Base64.getDecoder().decode(vector.get("privateKeyPkcs8Base64").asString())));
        var ciphertext = vector.get("request").get("encryptedCard").get("ciphertext").asString();

        assertThat(CardKeys.decrypt(key, ciphertext)).hasValueSatisfying(
                plaintext -> assertThat(plaintext).asString().isEqualTo(vector.get("plaintext").asString()));
        assertThat(CardKeys.decrypt(key, "AAAA" + ciphertext.substring(4))).isEmpty();
    }
}
