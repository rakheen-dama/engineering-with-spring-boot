plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// A Temporal workflow per clip, and ffmpeg. No database: what it knows is in Temporal and in storage.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation(libs.temporal.sdk)
    implementation(libs.temporal.opentracing)        // one trace per clip: Temporal's interceptor onto Boot's OpenTelemetry
    implementation("io.opentelemetry:opentelemetry-opentracing-shim")
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:s3")

    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    for (dir in listOf("storage-setup", "contracts")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
}

// No Paketo run image has ffmpeg: the image is built from Dockerfile, which copies this jar (run.sh does both).
tasks.bootJar {
    archiveFileName = "processing-service.jar"
}

tasks.bootBuildImage {
    enabled = false
}
