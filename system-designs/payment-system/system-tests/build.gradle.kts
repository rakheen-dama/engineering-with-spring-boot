plugins {
    id("ewsb.java-library")
}

// The design's contracts: every service (and both stand-ins) started as its own Spring context, on its own port, in
// this JVM (SystemUnderTest), with Postgres, Kafka, Kafka Connect (Debezium) and Redis in Testcontainers. Each
// episode's options are configuration properties on the service they change.
dependencies {
    testImplementation(project(":system-designs:payment-system:gateway"))
    testImplementation(project(":system-designs:payment-system:network"))
    testImplementation(project(":system-designs:payment-system:merchant"))
    testImplementation(project(":system-designs:payment-system:payment-service"))
    testImplementation(project(":system-designs:payment-system:card-vault"))
    testImplementation(project(":system-designs:payment-system:reconciliation-service"))
    testImplementation(project(":system-designs:payment-system:webhook-service"))

    // The services' own dependencies are on the runtime classpath only (they are `implementation`); what the tests
    // compile against is declared here.
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("org.apache.kafka:kafka-clients")                        // reads the change stream's topics
    testImplementation("org.postgresql:postgresql")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run the compose project's init script (a database and a user per service).
    inputs.file("../postgres/init.sql").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    // Seven Spring contexts per system, one system per test class.
    maxHeapSize = "1536m"
}
