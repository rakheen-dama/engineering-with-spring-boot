plugins {
    id("ewsb.java-library")
}

// The design's contracts: every service started as its own Spring context, on its own port, in this JVM
// (SystemUnderTest), with DynamoDB Local, an SQS stand-in and three Redis nodes in Testcontainers. Each episode's
// options are configuration properties on the service they change.
dependencies {
    testImplementation(project(":system-designs:news-feed:gateway"))
    testImplementation(project(":system-designs:news-feed:post-service"))
    testImplementation(project(":system-designs:news-feed:follow-service"))
    testImplementation(project(":system-designs:news-feed:feed-service"))

    // The services' own dependencies are on the runtime classpath only (they are `implementation`); what the tests
    // compile against is declared here.
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")                       // RestClient
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("io.lettuce:lettuce-core")                               // reads per cache node (episode 10)
    testImplementation(platform(libs.aws.bom))
    testImplementation("software.amazon.awssdk:dynamodb")
    testImplementation("software.amazon.awssdk:sqs")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "1536m"       // four Spring contexts per system, one system per test class
}

// Measurement sweeps (tag `measurement`): not contracts, so `test` leaves them out; `measure` runs them and writes
// their tables to build/measurements/.
//   ./gradlew :system-designs:news-feed:system-tests:measure      (load-tests/news-feed/measure.sh runs it too)
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("measurement")
    }
}

tasks.register<Test>("measure") {
    group = "verification"
    description = "Runs the measurement sweeps (cost of a page, cost of a post, where to put the celebrity threshold)."
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("measurement")
    }
    systemProperty("ewsb.measurements", layout.buildDirectory.dir("measurements").get().asFile.absolutePath)
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
}
