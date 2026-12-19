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
    implementation("com.github.ben-manes.caffeine:caffeine")
    implementation("org.apache.httpcomponents.client5:httpclient5")   // NeighboursConfig (version: Spring Boot)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.bootBuildImage {
    imageName = "ewsb-news-feed/feed-service"
}
