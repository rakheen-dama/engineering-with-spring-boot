plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    implementation("io.micrometer:context-propagation")     // a trace follows its work onto other threads (Parallel)
    // Low-level AWS SDK v2 clients, as in key-technologies/dynamodb: what a request costs is the lesson.
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:dynamodb")
    implementation("software.amazon.awssdk:sqs")
    implementation("software.amazon.awssdk:apache5-client")
    // Plain Lettuce (Boot-managed), no Spring Data Redis: which node gets which read is the lesson (episode 10).
    implementation("io.lettuce:lettuce-core")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.awaitility:awaitility")
}

tasks.bootBuildImage {
    imageName = "ewsb-news-feed/post-service"
}
