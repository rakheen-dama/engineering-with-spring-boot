plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // RestClient.Builder (Boot 4 auto-configures it in its own module), observed: calls to video-service carry the trace.
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    // The processing DAG runs on Temporal, wired by hand (as in multi-step-processes and key-technologies/temporal).
    implementation(libs.temporal.sdk)
    // One trace per video: Temporal's tracing interceptor (OpenTracing) onto Boot's OpenTelemetry, through OTel's shim.
    implementation(libs.temporal.opentracing)
    implementation("io.opentelemetry:opentelemetry-opentracing-shim")
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:s3")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

// Not bootBuildImage: transcoding needs the ffmpeg executable, which no Paketo run image has. Dockerfile builds the
// image from the boot jar (eclipse-temurin JRE + Ubuntu's ffmpeg); compose.yaml builds it.

tasks.bootJar {
    archiveFileName = "processing-service.jar"   // the name processing-service/Dockerfile copies
}

tasks.bootBuildImage {
    enabled = false                              // see above: compose.yaml builds the image from the Dockerfile
}
