package com.engineeringwithspringboot.apigateway.auth;

import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

/**
 * Stands in for the identity provider (Auth0, Cognito, Keycloak...): it signs tokens with its private
 * key, and the gateway checks them with the public key alone. One RSA key pair per app, made at start-up.
 */
@Component
public class IdentityProvider {

    public static final String ISSUER = "https://idp.example.test";

    private final JwtEncoder encoder;
    private final JwtDecoder decoder;

    public IdentityProvider() {
        var keys = rsaKeyPair();
        this.encoder = NimbusJwtEncoder.withKeyPair((RSAPublicKey) keys.getPublic(), (RSAPrivateKey) keys.getPrivate()).build();
        // Checks the signature, then exp and nbf (with 60 s of clock skew, the default).
        this.decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) keys.getPublic()).build();
    }

    public String issue(String user, Duration validFor) {
        return issue(user, Instant.now(), validFor);
    }

    public String issue(String user, Instant issuedAt, Duration validFor) {
        return issue(encoder, user, issuedAt, validFor);
    }

    /** What the gateway trusts: this provider's public key. */
    public JwtDecoder decoder() {
        return decoder;
    }

    public static String issue(JwtEncoder encoder, String user, Instant issuedAt, Duration validFor) {
        var claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(user)
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plus(validFor))
                .build();
        var header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public static java.security.KeyPair rsaKeyPair() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
