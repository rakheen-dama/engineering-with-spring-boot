package com.engineeringwithspringboot.newsfeed.follows.aws;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.SdkRequest;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttribute;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;
import software.amazon.awssdk.services.dynamodb.model.*;

/**
 * Asks DynamoDB what every request costs ({@code ReturnConsumedCapacity}) and adds it up per operation and table: the
 * contracts and the measurements count requests and capacity units, not time. Each request is also a span in the trace.
 */
@Component
public class DynamoMeter implements ExecutionInterceptor {

    /** Read or write units, depending on the operation. */
    public record Cost(long requests, double units) {

        Cost plus(Cost other) {
            return new Cost(requests + other.requests, units + other.units);
        }
    }

    private static final ExecutionAttribute<Observation> SPAN =
            new ExecutionAttribute<>(DynamoMeter.class.getName());

    private final Map<String, Cost> costs = new ConcurrentHashMap<>();
    private final ObservationRegistry observations;

    DynamoMeter(ObservationRegistry observations) {
        this.observations = observations;
    }

    /** Costs since the start, by "Operation table". */
    public Map<String, Cost> costs() {
        return new TreeMap<>(costs);
    }

    /** The cost so far of every operation on a table whose name starts with {@code prefix}. */
    public Cost cost(String prefix) {
        return costs.entrySet().stream().filter(e -> e.getKey().startsWith(prefix)).map(Map.Entry::getValue)
                .reduce(new Cost(0, 0), Cost::plus);
    }

    @Override
    public SdkRequest modifyRequest(Context.ModifyRequest context, ExecutionAttributes attributes) {
        var total = ReturnConsumedCapacity.TOTAL;
        return switch (context.request()) {
            case GetItemRequest r -> r.toBuilder().returnConsumedCapacity(total).build();
            case BatchGetItemRequest r -> r.toBuilder().returnConsumedCapacity(total).build();
            case QueryRequest r -> r.toBuilder().returnConsumedCapacity(total).build();
            case PutItemRequest r -> r.toBuilder().returnConsumedCapacity(total).build();
            case UpdateItemRequest r -> r.toBuilder().returnConsumedCapacity(total).build();
            case BatchWriteItemRequest r -> r.toBuilder().returnConsumedCapacity(total).build();
            case TransactWriteItemsRequest r -> r.toBuilder().returnConsumedCapacity(total).build();
            case SdkRequest other -> other;
        };
    }

    @Override
    public void beforeExecution(Context.BeforeExecution context, ExecutionAttributes attributes) {
        var operation = context.request().getClass().getSimpleName().replace("Request", "");
        attributes.putAttribute(SPAN, Observation.start("dynamodb " + operation, observations));
    }

    @Override
    public void afterExecution(Context.AfterExecution context, ExecutionAttributes attributes) {
        attributes.getAttribute(SPAN).stop();
        switch (context.response()) {
            case GetItemResponse r -> add("GetItem", List.of(r.consumedCapacity()));
            case BatchGetItemResponse r -> add("BatchGetItem", r.consumedCapacity());
            case QueryResponse r -> add("Query", List.of(r.consumedCapacity()));
            case PutItemResponse r -> add("PutItem", List.of(r.consumedCapacity()));
            case UpdateItemResponse r -> add("UpdateItem", List.of(r.consumedCapacity()));
            case BatchWriteItemResponse r -> add("BatchWriteItem", r.consumedCapacity());
            case TransactWriteItemsResponse r -> add("TransactWriteItems", r.consumedCapacity());
            default -> { }
        }
    }

    @Override
    public void onExecutionFailure(Context.FailedExecution context, ExecutionAttributes attributes) {
        var span = attributes.getAttribute(SPAN);
        if (span != null) {
            span.error(context.exception());
            span.stop();
        }
    }

    private void add(String operation, List<ConsumedCapacity> capacities) {
        for (var capacity : capacities) {
            costs.merge(operation + " " + capacity.tableName(), new Cost(1, capacity.capacityUnits()), Cost::plus);
        }
    }
}
