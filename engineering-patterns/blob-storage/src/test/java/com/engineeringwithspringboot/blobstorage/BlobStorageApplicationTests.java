package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

// Starts the app as it runs for real, with the reconciliation scheduler enabled.
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BlobStorageApplicationTests {

    @Autowired ApplicationContext context;

    @Test
    void contextLoadsWithTheReconciliationSchedulerRunning() {
        assertThat(context.getBeansOfType(ReconciliationScheduler.class)).hasSize(1);
    }
}
