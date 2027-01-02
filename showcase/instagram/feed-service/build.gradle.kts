plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// Everybody's feed: DynamoDB, and the queues it is kept up to date from.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:dynamodb")
    implementation("software.amazon.awssdk:sqs")
    implementation("software.amazon.awssdk:apache5-client")
    implementation("org.apache.httpcomponents.client5:httpclient5")      // a pooled connection is checked before it is used again
    implementation("com.github.ben-manes.caffeine:caffeine")             // what every reader of a popular account asks, kept for seconds

    testImplementation("org.awaitility:awaitility")
    testImplementation("com.networknt:json-schema-validator:3.0.9")        // messages, against contracts/schemas
}

tasks.withType<Test>().configureEach {
    // The tests run compose's own files and the contracts' examples.
    for (dir in listOf("contracts", "sqs")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
    inputs.file("../compose.yaml").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("compose")
}
