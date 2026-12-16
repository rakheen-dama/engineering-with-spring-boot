plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // RestClient.Builder (Boot 4 auto-configures it in its own module), observed: outgoing calls carry the trace.
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    // Thumbnails go to object storage (RustFS locally), as in blob-storage.
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:s3")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    // Unit tests for the parts that read the outside world (fetch deadlines); the contracts are in system-tests.
    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.bootBuildImage {
    imageName = "ewsb-news-aggregator/media-service"
}
