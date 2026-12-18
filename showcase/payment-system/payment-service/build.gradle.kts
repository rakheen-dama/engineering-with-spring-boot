plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// Merchants, payment intents, charges, idempotency keys; registers the Debezium connector.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's database init script: the real users, with their real rights.
    inputs.dir("../postgres").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    // The connector's config and the change events are compared with the contracts.
    inputs.dir("../contracts").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contracts")
}
