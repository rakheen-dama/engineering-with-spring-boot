package com.engineeringwithspringboot.showcase.dashboard;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * The showcase dashboard: one page at {@code http://127.0.0.1:31000} that shows which showcase app runs (locally or on
 * k3d) and starts or stops any app in {@code showcase/catalog.yaml}. It runs on the host, because it drives docker,
 * helm, kubectl, k3d and the apps' own scripts, and it runs only an allow-list of those ({@code exec.Commands}).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class DashboardApplication {

    public static final String CONFIG_NAME = "dashboard";

    public static void main(String[] args) {
        // k3d health checks send Host: <id>.localhost to 127.0.0.1:38080; the JDK HttpClient refuses a Host header
        // unless this is set before its first use (macOS doesn't resolve *.localhost for Java).
        System.setProperty("jdk.httpclient.allowRestrictedHeaders", "host");
        new SpringApplicationBuilder(DashboardApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
