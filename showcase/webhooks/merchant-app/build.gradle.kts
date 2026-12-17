plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// The demo merchant's server: NOT part of the platform. It receives webhooks, verifies them (Standard Webhooks),
// applies each once and books revenue; its admin API makes it misbehave on purpose.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.testcontainers:testcontainers-postgresql")
}
