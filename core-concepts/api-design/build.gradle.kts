plugins {
    id("ewsb.spring-boot-module")
    // Episode 4: generates the gRPC stubs from src/main/proto. Spring Boot 4.2 sets protoc's version.
    alias(libs.plugins.protobuf)
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    // JdbcClient and Flyway, no JPA: the SQL each option runs is part of the lesson.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    // Episodes 2 and 3: GraphQL next to REST (Spring for GraphQL, DataLoader batching).
    implementation("org.springframework.boot:spring-boot-starter-graphql")
    // Episode 4: an internal call over gRPC (part of Spring Boot itself since 4.1).
    implementation("org.springframework.boot:spring-boot-starter-grpc-server")
    implementation("org.springframework.boot:spring-boot-starter-grpc-client")
    // Episode 8: every endpoint needs a Keycloak JWT or an API key unless it is on the public list.
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    // Episode 9: token buckets in memory, one per caller.
    implementation(libs.bucket4j.core)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
}

protobuf {
    // The generators match the protobuf and gRPC runtime versions Spring Boot 4.2.0 manages. Boot's Gradle plugin
    // adds the grpc generator to every generate task once it is declared here.
    protoc {
        artifact = libs.protobuf.protoc.get().toString()
    }
    plugins {
        create("grpc") {
            artifact = libs.grpc.codegen.get().toString()
        }
    }
}

// The protobuf plugin's tool locator holds a callback that captures the Project (registered when Spring Boot's
// plugin reacts to it), which the configuration cache cannot store. Gradle then skips the cache for builds that
// run this task, instead of failing them.
tasks.withType<com.google.protobuf.gradle.GenerateProtoTask>().configureEach {
    notCompatibleWithConfigurationCache("protobuf-gradle-plugin 0.10.1 tool locator captures the Project")
}

// Episode 4's benchmark is tagged `benchmark`: left out of `test`, run on its own (numbers go in the README).
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("known-broken", "benchmark")
    }
}

tasks.register<Test>("benchmark") {
    description = "Runs the tests tagged 'benchmark' and prints their numbers."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("benchmark")
    }
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
}

// Tests read keycloak/ from the module folder (copied into containers), not from the classpath. Declared as test
// inputs, so a change there reruns the tests instead of reusing cached results (.github/scripts/check-test-inputs.py).
tasks.withType<Test>().configureEach {
    inputs.dir("keycloak").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("testFiles.keycloak")
}
