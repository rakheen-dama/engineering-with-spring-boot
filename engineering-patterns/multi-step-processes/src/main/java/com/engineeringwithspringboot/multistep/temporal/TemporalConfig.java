package com.engineeringwithspringboot.multistep.temporal;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import io.temporal.client.WorkflowClient;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wired by hand rather than with Temporal's Spring Boot starter: three beans, and
 * nothing hidden on screen.
 */
@Configuration
public class TemporalConfig {

    @Bean(destroyMethod = "shutdown")
    WorkflowServiceStubs temporalService(MultiStepProperties properties) {
        return WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder()
                .setTarget(properties.temporal().target())
                .build());
    }

    @Bean
    WorkflowClient workflowClient(WorkflowServiceStubs temporalService) {
        return WorkflowClient.newInstance(temporalService);
    }
}
