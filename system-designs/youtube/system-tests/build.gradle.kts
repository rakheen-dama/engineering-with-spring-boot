plugins {
    id("ewsb.java-library")
}

// The design's contracts: every service started as its own Spring context, on its own port, in this JVM
// (SystemUnderTest), with Postgres, Redis, RustFS, the edge cache and a Temporal dev server in Testcontainers. Each
// episode's options are configuration properties on the service they change.
dependencies {
    testImplementation(project(":system-designs:youtube:gateway"))
    testImplementation(project(":system-designs:youtube:video-service"))
    testImplementation(project(":system-designs:youtube:processing-service"))

    // The services' own dependencies are on the runtime classpath only (they are `implementation`); what the tests
    // compile against is declared here.
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")                       // RestClient
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("org.postgresql:postgresql")
    testImplementation("io.lettuce:lettuce-core")                               // Redis keys lost (episode 9)
    testImplementation(libs.temporal.sdk)                                       // workflow history (episodes 4b, 6)
    testImplementation(platform(libs.aws.bom))
    testImplementation("software.amazon.awssdk:s3")                             // what storage holds (episode 5)
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
}

// processing-service runs ffmpeg, and the tests make their videos and check what was published with ffmpeg and
// ffprobe. Their absolute paths come from the build's PATH: a bare "ffmpeg" would be looked up in the PATH the Gradle
// daemon started with, which may be older than the shell's (an IDE-started daemon). Install: brew install ffmpeg
// (macOS), apt-get install ffmpeg (Debian, Ubuntu; CI does).
fun onPath(name: String): Provider<String> = providers.environmentVariable("PATH").orElse("").map { path ->
    path.split(File.pathSeparator).map { File(it, name) }.firstOrNull { it.canExecute() }?.absolutePath ?: ""
}

tasks.withType<Test>().configureEach {
    // The tests run the compose project's init script (a database and a user per service) and its edge config.
    inputs.file("../postgres/init.sql").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    inputs.dir("../edge").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("edgeConfig")
    val ffmpeg = onPath("ffmpeg")
    val ffprobe = onPath("ffprobe")
    systemProperty("ewsb.ffmpeg", ffmpeg.get())
    systemProperty("ewsb.ffprobe", ffprobe.get())
    doFirst {
        if (ffmpeg.get().isEmpty() || ffprobe.get().isEmpty()) {
            throw GradleException("ffmpeg and ffprobe must be on the PATH: brew install ffmpeg, or apt-get install ffmpeg")
        }
    }
    // Three Spring contexts per system (four when episode 4 starts a second processing instance), plus ffmpeg
    // processes outside the heap.
    maxHeapSize = "1536m"
}

// Measurement sweeps (tag `measurement`): not contracts, so `test` leaves them out; `measure` runs them and writes
// their tables to build/measurements/. Run on an idle machine: the processing sweep times ffmpeg.
//   ./gradlew :system-designs:youtube:system-tests:measure      (load-tests/youtube/measure.sh runs it too)
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("measurement")
    }
}

tasks.register<Test>("measure") {
    group = "verification"
    description = "Runs the measurement sweeps (player stalls, processing time, upload bytes) and writes their tables."
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("measurement")
    }
    systemProperty("ewsb.measurements", layout.buildDirectory.dir("measurements").get().asFile.absolutePath)
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
}
