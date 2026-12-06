package com.engineeringwithspringboot.blobstorage;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

// Like @BlobStorageIntegrationTest, but with a real web server so RustFS can POST bucket
// events to /storage-events, and the bucket subscribed to them (the default
// storage.events.target-arn). Every class using it shares one context, which matters:
// the tunnel from RustFS to the app is JVM-wide (see TestcontainersConfiguration).
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "reconciliation.enabled=false")
@Import(TestcontainersConfiguration.class)
public @interface StorageEventsIntegrationTest {
}
