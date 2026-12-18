plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
    id("showcase.ui")       // the React UI (../ui) is built into this jar: one process, one URL
}

// The showcase dashboard: runs on the host (it drives docker, helm, kubectl, k3d and the apps' scripts), so it is a
// plain jar started by ../run.sh, never an image.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.yaml:snakeyaml")          // catalog.yaml (version from Boot's BOM)
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    archiveFileName = "dashboard.jar"
}

tasks.named("bootBuildImage") {
    enabled = false
}

tasks.named<Test>("test") {
    // CatalogTest reads the real catalogue; declared so the build cache reruns it when the catalogue changes.
    inputs.file("../../catalog.yaml").withPropertyName("catalog").withPathSensitivity(PathSensitivity.RELATIVE)
    // AppScriptsTest runs the real start scripts against stand-in tools.
    inputs.files("../../templates/run.sh", "../../webhooks/deploy/k3d.sh").withPropertyName("appScripts")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // The JDK HttpClient may only send a Host header (k3d health: 127.0.0.1:38080 with Host: <id>.localhost) when
    // this is set before its first use; DashboardApplication.main sets it too.
    systemProperty("jdk.httpclient.allowRestrictedHeaders", "host")
}
