plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// Counts the loans on four shard databases and publishes the lists. Nobody calls it.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")        // for the actuator only
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")              // PSQLException tells a refused value from a lost connection

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
    testImplementation("com.networknt:json-schema-validator:3.0.9")        // what is published, against contracts/events
}

tasks.withType<Test>().configureEach {
    maxParallelForks = 2        // each with a Postgres and a Kafka of its own, which all its classes share
    // The tests run compose's own files and the contracts' vectors.
    for (dir in listOf("contracts", "postgres")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
    inputs.file("../compose.yaml").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("compose")
}
