plugins {
    id("ewsb.spring-boot-module")
}

// Debezium runs inside Kafka Connect (its own container), not in the app, so no Debezium jars here
// and no Kafka version pin: the app only consumes the change topics with Spring Kafka.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-kafka")          // the change topics
    implementation("org.springframework.boot:spring-boot-starter-elasticsearch")  // episodes 1-3: the search copy
    implementation("org.springframework.boot:spring-boot-starter-data-redis")     // episode 7: the profile cache
    runtimeOnly("org.postgresql:postgresql")

    // `bootRun` starts this module's compose.yaml (project ewsb-change-data-capture).
    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.testcontainers:testcontainers-elasticsearch")
    testImplementation("org.awaitility:awaitility")
}
