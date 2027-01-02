plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// Posts, drafts and uploads: DynamoDB and its change stream, three Redis copies, and signed addresses for storage.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:dynamodb")
    implementation("software.amazon.awssdk:sqs")
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:apache5-client")
    implementation("io.lettuce:lettuce-core")                // plain, no Spring Data: which copy gets a read is ours to say

    testImplementation("org.awaitility:awaitility")
    testImplementation("com.networknt:json-schema-validator:3.0.9")        // messages, against contracts/schemas
}

tasks.withType<Test>().configureEach {
    // The tests run compose's own files and the contracts' examples.
    for (dir in listOf("contracts", "sqs", "storage-setup", "edge")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
    inputs.file("../compose.yaml").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("compose")
}
