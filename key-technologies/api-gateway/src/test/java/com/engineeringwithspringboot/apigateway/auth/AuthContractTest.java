package com.engineeringwithspringboot.apigateway.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Episode 3: the gateway authenticates, and the backend learns who the caller is from {@code X-User-Id}.
 * The proof is the header values the users service received.
 */
public abstract class AuthContractTest extends GatewayContractTest {

    @Autowired IdentityProvider idp;

    String bearer(String user) {
        return "Bearer " + idp.issue(user, Duration.ofMinutes(5));
    }

    @Test
    void aValidTokenReachesTheBackendAsItsUser() {
        var response = gateway().get("/me/profile", "Authorization", bearer("alice"));

        assertThat(response.status()).isEqualTo(200);
        assertThat(backend("users").received()).singleElement()
                .satisfies(r -> assertThat(r.header("X-User-Id")).containsExactly("alice"));
    }

    @Test
    void aClientCannotChooseWhoItIs() {
        var response = gateway().get("/me/profile", "Authorization", bearer("alice"), "X-User-Id", "admin");

        assertThat(backend("users").received()).singleElement()
                .satisfies(r -> assertThat(r.header("X-User-Id"))
                        .as("X-User-Id values the users service received")
                        .containsExactly("alice"));
        assertThat(response.body()).contains("\"userId\":\"alice\"");
    }

    @Test
    void noTokenStopsAtTheGateway() {
        var response = gateway().get("/me/profile", "X-User-Id", "admin");

        assertThat(backend("users").received()).isEmpty();
        assertThat(response.status()).isEqualTo(401);
    }

    @Test
    void anExpiredTokenStopsAtTheGateway() {
        // Expired ten minutes ago: past the decoder's 60 s of allowed clock skew.
        var expired = idp.issue("alice", Instant.now().minus(Duration.ofMinutes(20)), Duration.ofMinutes(10));

        var response = gateway().get("/me/profile", "Authorization", "Bearer " + expired);

        assertThat(backend("users").received()).isEmpty();
        assertThat(response.status()).isEqualTo(401);
    }

    @Test
    void aTokenSignedBySomeoneElseStopsAtTheGateway() {
        var keys = IdentityProvider.rsaKeyPair();
        var forger = NimbusJwtEncoder.withKeyPair((RSAPublicKey) keys.getPublic(), (RSAPrivateKey) keys.getPrivate()).build();
        var forged = IdentityProvider.issue(forger, "admin", Instant.now(), Duration.ofMinutes(5));

        var response = gateway().get("/me/profile", "Authorization", "Bearer " + forged);

        assertThat(backend("users").received()).isEmpty();
        assertThat(response.status()).isEqualTo(401);
    }
}
