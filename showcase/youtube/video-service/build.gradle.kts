plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// Clips, uploads and positions: Postgres, Redis, and signed addresses for storage and the edge.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")              // PSQLException names the constraint that refused
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:apache5-client")  // its timeouts and pool are set in Storage

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's own files: the database's init script, storage's setup, the edge.
    for (dir in listOf("postgres", "storage-setup", "edge", "contracts")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
}
