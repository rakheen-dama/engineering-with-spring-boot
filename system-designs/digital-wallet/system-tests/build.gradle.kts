plugins {
    id("ewsb.java-library")
}

// The design's contracts: every service (and the payment-network stand-in) started as its own Spring context, on its
// own port, in this JVM (SystemUnderTest), with Postgres and Kafka in Testcontainers (and a streaming replica for
// episode 11). Each episode's options are configuration properties on the service they change.
dependencies {
    testImplementation(project(":system-designs:digital-wallet:gateway"))
    testImplementation(project(":system-designs:digital-wallet:payment-network"))
    testImplementation(project(":system-designs:digital-wallet:wallet-service"))
    testImplementation(project(":system-designs:digital-wallet:notification-service"))
    testImplementation(project(":system-designs:digital-wallet:funding-service"))

    // The services' own dependencies are on the runtime classpath only (they are `implementation`); what the tests
    // compile against is declared here.
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("org.apache.kafka:kafka-clients")
    testImplementation("org.postgresql:postgresql")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run the compose project's init script (a database and a user per service) and the replica's script.
    inputs.dir("../postgres").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresScripts")
    // Five Spring contexts per system, one system per test class.
    maxHeapSize = "1536m"
}
