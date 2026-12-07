plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")      // polling, long polling, SSE
    implementation("org.springframework.boot:spring-boot-starter-websocket")   // episode 5
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")  // episodes 6-7: pub/sub, membership
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    // `bootRun` starts ../../compose.yaml (Postgres + Redis).
    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
}

// The README's results table: drives a running app (bootRun) with every transport.
//   ./gradlew :engineering-patterns:real-time-updates:measure -Pargs="clients=1000 rate=10 active=30 idle=30"
tasks.register<JavaExec>("measure") {
    group = "verification"
    description = "Measures latency, HTTP requests and DB reads per transport against a running app."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.engineeringwithspringboot.realtimeupdates.measure.Measure"
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    args = (project.findProperty("args") as String?)?.split(" ")?.filter { it.isNotBlank() } ?: emptyList()
}
