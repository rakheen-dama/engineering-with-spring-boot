package com.engineeringwithspringboot.postgres;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Episodes 9 and 9b: where the hot standby listens. The primary is Spring Boot's own DataSource. */
@ConfigurationProperties("ewsb.replica")
public record ReplicaProperties(String url, String username, String password) {
}
