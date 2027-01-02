import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    id("ewsb.java-library")
}

// Two suites. contractsTest checks ../contracts as files: they parse, their examples and test vectors hold, and the tables of
// routes, error codes and tokens are the code's. test is for the main flow end to end, with every service as its own Spring
// context in this JVM.
//
// contractsTest has a source set, and so a classpath, of its own: the OpenAPI parser needs the Jackson 2 build of
// swagger-core, and springdoc brings the Jackson 3 build of the same classes with the services.
val contractsTest = sourceSets.create("contractsTest")

dependencies {
    "contractsTestImplementation"(platform(SpringBootPlugin.BOM_COORDINATES))
    "contractsTestImplementation"("org.junit.jupiter:junit-jupiter")
    "contractsTestImplementation"("org.assertj:assertj-core")
    "contractsTestImplementation"("tools.jackson.core:jackson-databind")
    "contractsTestImplementation"("org.yaml:snakeyaml")
    "contractsTestImplementation"("io.swagger.parser.v3:swagger-parser:2.1.49")       // OpenAPI 3.1, $refs resolved
    "contractsTestImplementation"("com.networknt:json-schema-validator:3.0.9")        // the JSON schemas
    "contractsTestRuntimeOnly"("org.junit.platform:junit-platform-launcher")

    testImplementation(project(":instagram:gateway"))
    testImplementation(project(":instagram:post-service"))
    testImplementation(project(":instagram:follow-service"))
    testImplementation(project(":instagram:feed-service"))
    testImplementation(project(":instagram:processing-service"))

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.awaitility:awaitility")
}

val contractsTestTask = tasks.register<Test>("contractsTest") {
    description = "Checks ../contracts: OpenAPI, schemas, examples, test vectors, error codes. No containers."
    group = "verification"
    testClassesDirs = contractsTest.output.classesDirs
    classpath = contractsTest.runtimeClasspath
    useJUnitPlatform()
    inputs.dir("../contracts").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contracts")
    // It compares the tables of error codes, caller tokens, ports and routes with the services' sources and config, and with compose.yaml.
    inputs.files(fileTree("..") { include("*/src/main/java/**/*.java", "*/src/main/resources/*.yaml", ".env.example", "run.sh", "compose.yaml",
        "PLAN.md", "ACCEPTANCE.md", "edge/default.conf.template") })
        .withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("serviceSources")
}
tasks.named("check") { dependsOn(contractsTestTask) }

tasks.named<Test>("test") {
    // The end-to-end test runs compose's own files and needs Docker. Its ffmpeg is the one of processing-service's image (the
    // Dockerfile's stage `media`): Homebrew's can't write WebP.
    inputs.file("../processing-service/Dockerfile").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("dockerfile")
    inputs.file("../samples.py").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("samples")
    for (dir in listOf("storage-setup", "storage-events", "edge", "sqs", "contracts")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
    maxHeapSize = "1536m"
}
