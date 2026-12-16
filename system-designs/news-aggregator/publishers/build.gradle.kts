plugins {
    id("ewsb.spring-boot-module")
}

// The outside world: publishers' RSS feeds, their images and a WebSub hub. Not part of the aggregator; it keeps
// its state in memory and reports what it served (requests, 304s, bytes), which episode 4's contract reads.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // RestClient.Builder (Boot 4 auto-configures it in its own module), observed: outgoing calls carry the trace.
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
}

tasks.bootBuildImage {
    imageName = "ewsb-news-aggregator/publishers"
}
