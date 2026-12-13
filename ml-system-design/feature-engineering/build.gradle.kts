plugins {
    id("ewsb.spring-boot-module")
    // python/: synthetic world, offline features, training, evaluation. `train` runs before the Java tests and
    // puts the model, its fitted parameters and features.yaml on the classpath under ml/.
    id("ewsb.python-ml")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // Plain Lettuce (Boot-managed): the online store's commands (ZCOUNT over a window, a Lua decayed counter)
    // are part of the lesson.
    implementation("io.lettuce:lettuce-core")
    // features.yaml, the spec both languages read.
    implementation("org.yaml:snakeyaml")
    // The model Python exported runs inside the JVM: no separate serving container.
    implementation(libs.onnxruntime)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
}
