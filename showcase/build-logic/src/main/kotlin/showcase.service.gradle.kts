// Production defaults for every showcase Spring Boot service (showcase/CLAUDE.md, "Production defaults").
// Apply next to the repo's lesson convention:
//   plugins { id("ewsb.spring-boot-module"); id("showcase.service") }
// It adds: actuator + Prometheus registry, the OpenTelemetry starter (traces to Jaeger over OTLP), bean validation,
// springdoc (OpenAPI + Swagger UI), Testcontainers for tests, and names the bootBuildImage image
// showcase-<app>/<service>, where <app> is the parent project's name (the catalog id).

import org.springframework.boot.gradle.tasks.bundling.BootBuildImage

dependencies {
    "implementation"("org.springframework.boot:spring-boot-starter-actuator")
    "implementation"("org.springframework.boot:spring-boot-starter-opentelemetry")
    "implementation"("org.springframework.boot:spring-boot-starter-validation")
    "implementation"("io.micrometer:micrometer-registry-prometheus")
    "implementation"("org.springdoc:springdoc-openapi-starter-webmvc-ui:${ShowcaseVersions.SPRINGDOC}")

    "testImplementation"("org.springframework.boot:spring-boot-starter-test")
    "testImplementation"("org.springframework.boot:spring-boot-testcontainers")
    "testImplementation"("org.testcontainers:testcontainers-junit-jupiter")
}

plugins.withId("org.springframework.boot") {
    tasks.named<BootBuildImage>("bootBuildImage") {
        imageName = "showcase-${project.parent!!.name}/${project.name}"
    }
}
