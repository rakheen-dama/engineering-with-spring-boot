import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    id("ewsb.java-library")
}

// Two suites. contractsTest checks ../contracts as files: they parse, their examples and test vectors hold, and the
// error codes are the code's. test is the main flow end to end, with every service as its own Spring context in this JVM.
//
// contractsTest has a source set, and so a classpath, of its own: the OpenAPI parser needs the Jackson 2 build of
// swagger-core, and springdoc brings the Jackson 3 build of the same classes with the services.
val contractsTest = sourceSets.create("contractsTest")

dependencies {
    "contractsTestImplementation"(platform(SpringBootPlugin.BOM_COORDINATES))
    "contractsTestImplementation"("org.junit.jupiter:junit-jupiter")
    "contractsTestImplementation"("org.assertj:assertj-core")
    "contractsTestImplementation"("tools.jackson.core:jackson-databind")
    "contractsTestImplementation"("io.swagger.parser.v3:swagger-parser:2.1.49")       // OpenAPI 3.1, $refs resolved
    "contractsTestImplementation"("com.networknt:json-schema-validator:3.0.9")        // the event schemas
    "contractsTestRuntimeOnly"("org.junit.platform:junit-platform-launcher")

    testImplementation(project(":payment-system:gateway"))
    testImplementation(project(":payment-system:payment-service"))
    testImplementation(project(":payment-system:card-vault"))
    testImplementation(project(":payment-system:reconciliation-service"))
    testImplementation(project(":payment-system:webhook-service"))
    testImplementation(project(":payment-system:card-network"))
    testImplementation(project(":payment-system:demo-shop"))

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("org.postgresql:postgresql")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
    testImplementation("org.apache.kafka:kafka-clients")
}

val contractsTestTask = tasks.register<Test>("contractsTest") {
    description = "Checks ../contracts: OpenAPI, schemas, examples, test vectors, error codes. No containers."
    group = "verification"
    testClassesDirs = contractsTest.output.classesDirs
    classpath = contractsTest.runtimeClasspath
    useJUnitPlatform()
    inputs.dir("../contracts").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contracts")
    // It compares the error-code table with the services' sources.
    inputs.files(fileTree("..") { include("*/src/main/java/**/*.java") })
        .withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("serviceSources")
}
tasks.named("check") { dependsOn(contractsTestTask) }

tasks.named<Test>("test") {
    // The end-to-end test runs compose's database init script (one database and one user per service).
    inputs.dir("../postgres").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    failOnNoDiscoveredTests = false     // until the services exist (stage 2)
    maxHeapSize = "1536m"
}
