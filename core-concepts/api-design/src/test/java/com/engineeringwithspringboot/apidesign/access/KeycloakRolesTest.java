package com.engineeringwithspringboot.apidesign.access;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.security.KeycloakRoles;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

/** The claims of a real Keycloak access token for alice (trimmed), read two ways. */
class KeycloakRolesTest {

    static final Jwt ALICE = Jwt.withTokenValue("token").header("alg", "RS256")
            .subject("48ea68fe-1178-4c79-8797-adf567df8d27")
            .claim("preferred_username", "alice")
            .claim("realm_access", Map.of("roles", List.of("customer")))
            .claim("scope", "email profile")
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();

    @Test
    void springsDefaultSeesOnlyScopesSoEveryRoleCheckFails() {
        var auth = new JwtAuthenticationConverter().convert(ALICE);

        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .filteredOn(a -> !a.startsWith("FACTOR_"))   // Spring Security 7 also records how the caller authenticated
                .containsExactlyInAnyOrder("SCOPE_email", "SCOPE_profile");
        assertThat(auth.getName()).as("the opaque subject, not the username").startsWith("48ea68fe");
    }

    @Test
    void keycloakRolesReadsRealmRolesAndTheUsername() {
        var auth = new KeycloakRoles().convert(ALICE);

        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_customer");
        assertThat(auth.getName()).isEqualTo("alice");
    }
}
