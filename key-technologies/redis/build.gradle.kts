plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // Plain Lettuce (Boot-managed), not Spring Data Redis: SET NX PX, WAIT, EVAL, XAUTOCLAIM and
    // CLUSTER KEYSLOT are the lesson, so the code calls them by name.
    implementation("io.lettuce:lettuce-core")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.awaitility:awaitility")
}

// Tests read cluster/ from the module folder (copied into containers), not from the classpath. Declared as test
// inputs, so a change there reruns the tests instead of reusing cached results (.github/scripts/check-test-inputs.py).
tasks.withType<Test>().configureEach {
    inputs.dir("cluster").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("testFiles.cluster")
}
