package com.engineeringwithspringboot.apidesign.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * API keys identify programs (a partner's reporting job, our own booking service), not people. Only the SHA-256
 * of a key is stored, so a leaked table does not leak keys. Keys are long and random, so a fast hash is enough.
 */
@Component
public class ApiKeys {

    private final JdbcClient jdbc;

    public ApiKeys(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Caller> find(String key) {
        return jdbc.sql("SELECT name, role FROM api_keys WHERE key_hash = ?").param(sha256(key))
                .query((rs, n) -> new Caller(rs.getString("name"), Set.of(rs.getString("role")))).optional();
    }

    static String sha256(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
