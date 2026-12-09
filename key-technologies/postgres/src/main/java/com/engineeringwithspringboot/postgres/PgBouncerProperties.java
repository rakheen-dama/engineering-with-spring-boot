package com.engineeringwithspringboot.postgres;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Episode 7b: where PgBouncer listens, and the role the app instances log in as. */
@ConfigurationProperties("ewsb.pgbouncer")
public record PgBouncerProperties(String url, String username, String password) {
}
