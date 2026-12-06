package com.engineeringwithspringboot.blobstorage;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

// The background sweep is off so it cannot settle records a test is about to check;
// tests call ReconciliationService directly instead.
// The bucket is not subscribed to storage events either: with no web server there is
// nothing to receive them, and these tests settle uploads through completeUpload.
// Event-driven tests use @StorageEventsIntegrationTest.
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest(properties = {"reconciliation.enabled=false", "storage.events.target-arn="})
@Import(TestcontainersConfiguration.class)
public @interface BlobStorageIntegrationTest {
}
