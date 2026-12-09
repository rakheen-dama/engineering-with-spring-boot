plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // Plain KafkaProducer / KafkaConsumer / KafkaShareConsumer / Admin from kafka-clients, so the settings
    // each episode is about (acks, idempotence, commit timing, linger) stay on screen. Spring Kafka is used
    // where it is the idiomatic tool: KafkaTemplate, listener containers and non-blocking retry topics.
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    // Postgres holds the services' own state: the tracking view, applied scans, sent notifications.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    // Episode 5: drops the broker's replies so the producer retries a write the broker already has.
    testImplementation("org.testcontainers:testcontainers-toxiproxy")
    testImplementation("org.awaitility:awaitility")
}
