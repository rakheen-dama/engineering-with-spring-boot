plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// Where every driver is, on three Redis servers, and who is on a ride, from Kafka.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("io.lettuce:lettuce-core")                // plain, no Spring Data: its work is done by a few Lua scripts
    implementation(libs.h3)                                  // which region a place is in; a native library

    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's own files and the contracts' vectors.
    for (dir in listOf("contracts")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
    inputs.file("../compose.yaml").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("compose")
}
