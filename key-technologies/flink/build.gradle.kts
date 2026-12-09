plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    // Flink runs embedded: a MiniCluster (one JobManager, several TaskManagers) inside the app's JVM.
    // The classic DataStream API, not the Table API: keyBy, windows, state and timers are the lesson.
    implementation(libs.flink.streaming.java)
    implementation(libs.flink.clients)
    implementation(libs.flink.runtime.web)            // the Flink dashboard on :8081 under bootRun
    implementation(libs.flink.statebackend.rocksdb)
    implementation(libs.flink.connector.base)
    implementation(libs.flink.connector.kafka)
    implementation(libs.flink.cep)                    // episode 9: "small then large" pattern
    // The app's own producer (POST /clicks). No Spring Kafka: it expects Boot's newer kafka-clients.
    implementation("org.apache.kafka:kafka-clients")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

// Spring Boot manages kafka-clients 4.4.0; the Flink Kafka connector's exactly-once sink only works
// with the version it was built against (see gradle/libs.versions.toml).
val flinkKafkaClients = libs.versions.flink.kafka.clients.get()
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.apache.kafka") {
            useVersion(flinkKafkaClients)
            because("flink-connector-kafka ${libs.versions.flink.connector.kafka.get()} is built against Kafka $flinkKafkaClients")
        }
    }
}

// RocksDB loads a native library; Java 24+ warns unless native access is granted.
val flinkJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")

tasks.withType<Test>().configureEach {
    maxHeapSize = "2g"   // the MiniCluster's TaskManagers live in the test JVM
    jvmArgs(flinkJvmArgs)
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    jvmArgs(flinkJvmArgs)
}
