package com.engineeringwithspringboot.showcase.paymentsystem.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigInteger;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What a browser does: cookies, the CSRF header, and the card fields' encryption (contracts/card-fields.md). */
final class Browser {

    private static final JsonMapper JSON = new JsonMapper();

    private final CookieManager cookies = new CookieManager();
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).cookieHandler(cookies).build();

    static Browser signedIn(String copperbell, String user) {
        var browser = new Browser();
        browser.send("GET", copperbell + "/api/session", null);       // hands out the CSRF cookie
        var session = browser.send("POST", copperbell + "/api/session", Map.of("username", user, "password", Copperbell.PASSWORD));
        assertThat(session.path("username").asString()).as(session.toString()).isEqualTo(user);
        return browser;
    }

    JsonNode get(String url) {
        return send("GET", url, null);
    }

    JsonNode post(String url, Object body, String... headers) {
        return send("POST", url, body, headers);
    }

    /** A card typed into the card fields; the answer is what the shop's page gets. */
    String token(String copperbell, String number) {
        var key = get(copperbell + "/v1/elements/key");
        var card = "{\"number\":\"%s\",\"expMonth\":12,\"expYear\":2035,\"cvc\":\"123\",\"issuedAt\":%d}"
                .formatted(number, key.path("now").asLong());
        try {
            var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.ENCRYPT_MODE, KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(
                            integer(key.at("/jwk/n")), integer(key.at("/jwk/e")))),
                    new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
            var ciphertext = Base64.getEncoder().encodeToString(cipher.doFinal(card.getBytes(UTF_8)));
            return post(copperbell + "/v1/tokens", Map.of("encryptedCard",
                            Map.of("version", 1, "keyId", key.path("keyId").asString(), "ciphertext", ciphertext)),
                    "Authorization", "Bearer pk_test_demo00000000000000000000").path("id").asString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BigInteger integer(JsonNode base64url) {
        return new BigInteger(1, Base64.getUrlDecoder().decode(base64url.asString()));
    }

    private JsonNode send(String method, String url, Object body, String... headers) {
        var request = HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(JSON.writeValueAsString(body)));
        cookies.getCookieStore().getCookies().stream().filter(cookie -> cookie.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue).forEach(token -> request.setHeader("X-XSRF-TOKEN", token));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        try {
            return JSON.readTree(http.send(request.build(), BodyHandlers.ofString()).body());
        } catch (IOException e) {
            throw new IllegalStateException(method + " " + url, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
