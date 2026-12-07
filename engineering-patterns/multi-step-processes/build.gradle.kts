plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-kafka")       // episode 6: choreography
    implementation(libs.temporal.sdk)                                          // episodes 7-9: durable execution
    implementation(libs.dbos.transact)                                         // episode 10: durable execution in Postgres

    // Episode 11: change data capture, embedded in the app.
    implementation(libs.debezium.api)
    implementation(libs.debezium.embedded)
    implementation(libs.debezium.connector.postgres)
    implementation(libs.debezium.storage.jdbc)
    implementation(libs.debezium.storage.common)   // storage-jdbc needs it at runtime but only declares it "provided"
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    // `bootRun` starts ../../compose.yaml (with the kafka and temporal profiles).
    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation(libs.temporal.testing)
    testImplementation("org.awaitility:awaitility")
}

// Debezium is built against a newer Kafka than Spring Boot manages. Keep every Kafka jar
// (clients, Connect) on Boot's version so Spring Kafka runs on what Boot tested.
// Debezium 3.7.1 was checked against Kafka 4.2.2 in a spike, and runs on 4.4.0 in the module's CDC tests.
val kafkaForBoot = libs.versions.boot.kafka.get()
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.apache.kafka") {
            useVersion(kafkaForBoot)
            because("Spring Boot manages Kafka $kafkaForBoot")
        }
    }
}
