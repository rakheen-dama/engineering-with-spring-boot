plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // JdbcClient and Flyway, no JPA: the SQL (and what EXPLAIN says about it) is the lesson.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
}

// Tests read docker/, replication/ from the module folder (copied into containers), not from the classpath. Declared as test
// inputs, so a change there reruns the tests instead of reusing cached results (.github/scripts/check-test-inputs.py).
tasks.withType<Test>().configureEach {
    inputs.dir("docker").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("testFiles.docker")
    inputs.dir("replication").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("testFiles.replication")
}
