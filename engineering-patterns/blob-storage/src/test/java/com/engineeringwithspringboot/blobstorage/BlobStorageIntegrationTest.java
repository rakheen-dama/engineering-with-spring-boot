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
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest(properties = "reconciliation.enabled=false")
@Import(TestcontainersConfiguration.class)
public @interface BlobStorageIntegrationTest {
}
