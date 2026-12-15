plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // The app's own tables (payments, holds, rides...) and a read-only look at Temporal's tables.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    // The plain SDK, wired by hand (TemporalConfig): no starter, so every option is on screen.
    implementation(libs.temporal.sdk)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation(libs.temporal.testing)   // WorkflowReplayer: replay a recorded history offline
    testImplementation("org.awaitility:awaitility")
}

// Tests read temporal/ from the module folder (copied into containers), not from the classpath. Declared as test
// inputs, so a change there reruns the tests instead of reusing cached results (.github/scripts/check-test-inputs.py).
tasks.withType<Test>().configureEach {
    inputs.dir("temporal").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("testFiles.temporal")
}
