plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// Athletes, friendships, activities and routes: four shard databases, old routes in object storage, an outbox to Kafka.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")              // PSQLException names the constraint that refused
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:apache5-client")

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
    testImplementation("com.networknt:json-schema-validator:3.0.9")        // what is published, against contracts/events
}

tasks.withType<Test>().configureEach {
    // The tests run compose's own files and the contracts' vectors.
    for (dir in listOf("contracts", "postgres", "storage-setup")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
}
