plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // The low-level AWS SDK v2 client, not the Enhanced Client or Spring Cloud AWS: ReturnConsumedCapacity,
    // ScannedCount, condition expressions and stream records are the lesson, so the code asks for them by name.
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:dynamodb")
    implementation("software.amazon.awssdk:apache5-client")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.awaitility:awaitility")
}
