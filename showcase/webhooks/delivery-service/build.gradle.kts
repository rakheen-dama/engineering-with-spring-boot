plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// The data plane: the endpoint replica, fan-out, deliveries, attempts, retries, the breaker, signing, replay.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    // Webhook attempts: DNS lookups go through the egress guard; no redirects.
    implementation("org.apache.httpcomponents.client5:httpclient5")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")   // in-memory span exporter
}
