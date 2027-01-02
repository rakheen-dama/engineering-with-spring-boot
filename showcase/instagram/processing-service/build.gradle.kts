plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// A Temporal workflow per draft, and ffmpeg. No database: what it knows is in Temporal and in storage.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation(libs.temporal.sdk)
    implementation(libs.temporal.opentracing)        // one trace per draft: Temporal's interceptor onto Boot's OpenTelemetry
    implementation("io.opentelemetry:opentelemetry-opentracing-shim")
    implementation(platform(libs.aws.bom))
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:apache5-client")

    testImplementation("org.awaitility:awaitility")
    testImplementation(libs.temporal.testing)                            // replays a run's history
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
    testImplementation("com.networknt:json-schema-validator:3.0.9")        // what is reported, against contracts/schemas
}

// The tests make their photos and films, and `test` runs the service, with this machine's ffmpeg (brew install ffmpeg). Absolute paths
// from the build's PATH: the Gradle daemon's own may be older.
fun onPath(name: String): Provider<String> = providers.environmentVariable("PATH").orElse("").map { path ->
    path.split(File.pathSeparator).map { File(it, name) }.firstOrNull { it.canExecute() }?.absolutePath ?: ""
}

tasks.withType<Test>().configureEach {
    for (dir in listOf("storage-setup", "storage-events", "contracts")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
    inputs.file("../compose.yaml").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("compose")
    inputs.file("Dockerfile").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("dockerfile")       // its ffmpeg is the tests', too
    systemProperty("test.ffmpeg", onPath("ffmpeg").get())
    systemProperty("test.ffprobe", onPath("ffprobe").get())
    systemProperty("test.docker", onPath("docker").get())
}

tasks.test {
    useJUnitPlatform { excludeTags("image") }
}

// What depends on the image (its ffmpeg, the limits, which need Linux, and being killed): the service in a container as
// compose.yaml runs it. Built from the Dockerfile and the boot jar.
val imageTest = tasks.register<Test>("imageTest") {
    group = "verification"
    description = "Runs the service in its own image, with compose's limits."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("image") }
    dependsOn(tasks.bootJar)
    inputs.files(tasks.bootJar).withPathSensitivity(PathSensitivity.NONE).withPropertyName("bootJar")
    shouldRunAfter(tasks.test)
}

tasks.check {
    dependsOn(imageTest)
}

// No Paketo run image has ffmpeg: the image is built from Dockerfile, which copies this jar (run.sh does both).
tasks.bootJar {
    archiveFileName = "processing-service.jar"
}

tasks.bootBuildImage {
    enabled = false
}
