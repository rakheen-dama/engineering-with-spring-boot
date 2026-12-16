package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import java.math.BigInteger;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/**
 * What the card iframe's script (card-vault's card.js) does in the customer's browser, in Java: send the card to
 * {@code POST /v1/tokens} on the payment system's origin with the publishable key, either as fields (hosted) or
 * encrypted with card-vault's public key first (RSA-OAEP with SHA-256, as WebCrypto does it).
 */
public final class Browser {

    private final URI gateway;

    public Browser(URI gateway) {
        this.gateway = gateway;
    }

    public String tokenize(String publishableKey, String number, boolean encrypt) {
        var card = Map.of("number", number, "expMonth", 12, "expYear", 2030, "cvc", "123");
        Object body = encrypt ? Map.of("encryptedCard", encrypt(Http.json(card))) : Map.of("card", card);
        return Http.send("POST", gateway.resolve("/v1/tokens"), Map.of("Authorization", "Bearer " + publishableKey),
                Http.json(body), Duration.ofSeconds(10)).ok().path("id").asString();
    }

    private String encrypt(String plaintext) {
        var jwk = Http.get(gateway.resolve("/v1/elements/key")).ok();
        try {
            var decoder = Base64.getUrlDecoder();
            var key = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(
                    new BigInteger(1, decoder.decode(jwk.path("n").asString())),
                    new BigInteger(1, decoder.decode(jwk.path("e").asString()))));
            var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256,
                    PSource.PSpecified.DEFAULT));
            return Base64.getEncoder().encodeToString(cipher.doFinal(plaintext.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
