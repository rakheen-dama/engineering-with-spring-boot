plugins {
    id("ewsb.java-library")
}

// The main flow end to end: every service started as its own Spring context in this JVM, on its own port, with
// Postgres and Kafka in Testcontainers (the images of compose.yaml), driven through the gateway's /api.
dependencies {
    testImplementation(project(":webhooks:gateway"))
    testImplementation(project(":webhooks:orders-service"))
    testImplementation(project(":webhooks:subscription-service"))
    testImplementation(project(":webhooks:delivery-service"))
    testImplementation(project(":webhooks:merchant-app"))

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("org.postgresql:postgresql")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
    testImplementation("org.apache.kafka:kafka-clients")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's database init script (one database and one user per service).
    inputs.dir("../postgres").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    maxHeapSize = "1536m"
}
