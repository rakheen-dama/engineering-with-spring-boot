plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// Webhook endpoints and deliveries, from the change stream.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    // Webhook attempts: DNS lookups go through the address check, and no redirects are followed.
    implementation("org.apache.httpcomponents.client5:httpclient5")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")   // spans kept in memory
}

tasks.withType<Test>().configureEach {
    // The tests run compose's database init script: the real users, with their real rights.
    inputs.dir("../postgres").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    // The recorded changes and the signature's worked example.
    inputs.dir("../contracts").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contracts")
}
