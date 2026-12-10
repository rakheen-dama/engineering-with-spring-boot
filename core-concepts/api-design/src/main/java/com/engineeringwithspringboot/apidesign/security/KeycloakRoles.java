package com.engineeringwithspringboot.apidesign.security;

import java.util.Collection;
import java.util.List;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Keycloak puts realm roles in {@code realm_access.roles}; Spring Security's default converter reads only the
 * {@code scope} claim ({@code SCOPE_email}, {@code SCOPE_profile}), so without this every role check fails.
 * The caller's name is the Keycloak username, not the opaque {@code sub}.
 */
public class KeycloakRoles implements Converter<Jwt, AbstractAuthenticationToken> {

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        var realm = jwt.getClaimAsMap("realm_access");
        @SuppressWarnings("unchecked")
        var roles = realm == null ? List.<String>of() : (Collection<String>) realm.getOrDefault("roles", List.of());
        var authorities = roles.stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
        return new JwtAuthenticationToken(jwt, authorities, jwt.getClaimAsString("preferred_username"));
    }
}
