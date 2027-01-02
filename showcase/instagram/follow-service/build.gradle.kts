plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// Who follows whom: DynamoDB and its change stream.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:dynamodb")
    implementation("software.amazon.awssdk:sqs")
    implementation("software.amazon.awssdk:apache5-client")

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
