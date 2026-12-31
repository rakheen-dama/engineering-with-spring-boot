plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// The newest lists in Redis, copied from the compacted topic, and the catalogue of titles.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("io.lettuce:lettuce-core")                // plain, no Spring Data: its work is an HGET and four short Lua scripts

    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    maxParallelForks = 2                                     // each with a Kafka of its own
    // The tests run compose's own files and the contracts' vectors.
    for (dir in listOf("contracts")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
    inputs.file("../compose.yaml").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("compose")
}

// BurstTest runs the jar as compose does.
tasks.named<Test>("test") {
    val jar = tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar").flatMap { it.archiveFile }
    inputs.file(jar).withPathSensitivity(PathSensitivity.NONE).withPropertyName("jar")
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dtop-titles.jar=${jar.get().asFile}") })
}
