package com.engineeringwithspringboot.uber.matching;

import com.engineeringwithspringboot.uber.matching.MatchingProperties.EngineOption;
import com.engineeringwithspringboot.uber.matching.MatchingProperties.Intake;
import com.engineeringwithspringboot.uber.matching.engine.DelayQueueEngine;
import com.engineeringwithspringboot.uber.matching.engine.Engine;
import com.engineeringwithspringboot.uber.matching.engine.ThreadEngine;
import com.engineeringwithspringboot.uber.matching.lock.LeaseLock;
import com.engineeringwithspringboot.uber.matching.lock.MemoryLock;
import com.engineeringwithspringboot.uber.matching.lock.OfferLock;
import com.engineeringwithspringboot.uber.matching.lock.RedisTtlLock;
import com.engineeringwithspringboot.uber.matching.lock.StatusLock;
import com.engineeringwithspringboot.uber.matching.step.LocationClient;
import com.engineeringwithspringboot.uber.matching.step.PushClient;
import com.engineeringwithspringboot.uber.matching.step.RideClient;
import com.engineeringwithspringboot.uber.matching.step.Steps;
import com.engineeringwithspringboot.uber.matching.workflow.TemporalWorkers;
import com.engineeringwithspringboot.uber.matching.workflow.WorkflowEngine;
import io.opentelemetry.api.OpenTelemetry;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** The episodes' options, each chosen by one property (MatchingProperties). */
@Configuration
class Options {

    @Bean
    Engine engine(MatchingProperties properties, Steps steps, ObjectProvider<MatchRedis> redis, JsonMapper json,
                  ObjectProvider<OpenTelemetry> telemetry) {
        if (properties.intake() == Intake.COMMIT_AFTER_MATCH && properties.engine() != EngineOption.THREAD) {
            throw new IllegalStateException("matching.intake=commit-after-match needs matching.engine=thread");
        }
        return switch (properties.engine()) {
            case THREAD -> new ThreadEngine(steps, properties.rules());
            case DELAY_QUEUE_NAIVE -> new DelayQueueEngine(steps, properties.rules(), redis.getObject(), json, false);
            case DELAY_QUEUE -> new DelayQueueEngine(steps, properties.rules(), redis.getObject(), json, true);
            case WORKFLOW -> new WorkflowEngine(new TemporalWorkers(properties.temporal(), steps,
                    telemetry.getIfAvailable(OpenTelemetry::noop)), properties);
        };
    }

    @Bean
    OfferLock offerLock(MatchingProperties properties, RideClient rides, ObjectProvider<MatchRedis> redis) {
        return switch (properties.offerLock()) {
            case MEMORY -> new MemoryLock();
            case STATUS -> new StatusLock(rides);
            case REDIS_TTL -> new RedisTtlLock(redis.getObject());
            case LEASE -> new LeaseLock();
        };
    }

    /** Opened only by the options that use it. */
    @Bean
    @Lazy
    MatchRedis matchRedis(MatchingProperties properties) {
        return new MatchRedis(properties.redis());
    }

    @Bean
    RideClient rideClient(MatchingProperties properties, RestClient.Builder http) {
        return new RideClient(client(http, properties.rideUrl()));
    }

    @Bean
    LocationClient locationClient(MatchingProperties properties, RestClient.Builder http) {
        return new LocationClient(client(http, properties.locationUrl()));
    }

    @Bean
    PushClient pushClient(MatchingProperties properties, RestClient.Builder http) {
        return new PushClient(client(http, properties.pushUrl()));
    }

    /** Every call has a timeout. Who repeats it, and for how long, is the engine's decision. */
    private static RestClient client(RestClient.Builder http, URI url) {
        var requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        requests.setReadTimeout(Duration.ofSeconds(2));
        return http.clone().baseUrl(url.toString()).requestFactory(requests).build();
    }
}
