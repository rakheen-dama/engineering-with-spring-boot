package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties.User;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** The dashboard's accounts, from the configuration. One that is incomplete stops the gateway from starting. */
@Component
class Accounts {

    private final Map<String, User> byName = new LinkedHashMap<>();
    private final String nobodysPassword = UUID.randomUUID().toString();

    Accounts(GatewayProperties properties) {
        for (var user : properties.users()) {
            if (blank(user.username()) || blank(user.password()) || user.role() == null
                    || blank(user.merchantId()) != (user.role() == User.Role.OPERATOR)) {
                throw new IllegalStateException("gateway.users: " + user
                        + " needs a username, a password and a role, and a merchant-id if it is a merchant's");
            }
            if (byName.put(user.username(), user) != null) {
                throw new IllegalStateException("gateway.users: " + user + " is there twice");
            }
        }
    }

    Optional<User> find(String username) {
        return Optional.ofNullable(byName.get(username));
    }

    /** Does the same work for a username that doesn't exist, so the time it takes says nothing. */
    Optional<User> check(String username, String password) {
        var user = byName.get(username);
        var expected = user == null ? nobodysPassword : user.password();
        var right = MessageDigest.isEqual(sha256(expected), sha256(password));
        return right ? Optional.ofNullable(user) : Optional.empty();
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
