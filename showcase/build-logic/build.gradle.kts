plugins {
    `kotlin-dsl`
}

dependencies {
    // showcase.service configures bootBuildImage, so it needs the Spring Boot plugin's classes.
    implementation(libs.spring.boot.gradle.plugin)
}
